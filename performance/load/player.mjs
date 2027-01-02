import { decodeFrame, encodeFrame } from './stomp.mjs';

const APP = 'http://web:8080';
const API = `${APP}/api/v1`;
const HEARTBEAT_MS = 10_000;
const TIME_LIMIT_MS = 15_000;

/** One signed in player, with its own session and WebSocket, using the same API as the interface. */
export class Player {
  cookies = new Map();
  handlers = new Map();

  constructor(username, samples) {
    this.username = username;
    this.samples = samples;
  }

  /** Signs in by the page of Keycloak. It happens before any measurement. */
  async signIn(password) {
    let response = await this.follow(`${APP}/oauth2/authorization/keycloak`);
    const form = /<form[^>]*action="([^"]*)"/.exec(await response.text())?.[1].replaceAll('&amp;', '&');
    if (!form) {
      throw new Error('A página de login do Keycloak não abriu.');
    }
    response = await this.follow(form, {
      method: 'POST',
      body: new URLSearchParams({ username: this.username, password }),
    });
    await response.arrayBuffer();
    this.playerId = (await this.call('GET', '/auth/me')).playerId;
    this.csrf = await this.call('GET', '/auth/csrf');
  }

  async follow(url, options = {}) {
    for (let redirects = 0; redirects < 10; redirects++) {
      const response = await fetch(url, {
        ...options,
        redirect: 'manual',
        headers: { cookie: this.cookiesOf(url) },
        signal: AbortSignal.timeout(TIME_LIMIT_MS),
      });
      this.keepCookies(url, response);
      const location = response.headers.get('location');
      if (!location) {
        return response;
      }
      await response.arrayBuffer();
      url = new URL(location, url).href;
      options = {};
    }
    throw new Error('O login não parou de redirecionar.');
  }

  cookiesOf(url) {
    return [...(this.cookies.get(new URL(url).host) ?? [])].map(([name, value]) => `${name}=${value}`).join('; ');
  }

  keepCookies(url, response) {
    const { host } = new URL(url);
    const jar = this.cookies.get(host) ?? new Map();
    this.cookies.set(host, jar);
    for (const cookie of response.headers.getSetCookie()) {
      const [, name, value] = /^([^=]+)=([^;]*)/.exec(cookie);
      jar.set(name, value);
    }
  }

  /**
   * The time goes from the request to the last byte of the answer, through the web proxy.
   *
   * @param path starts with the resource; the IDs are hidden in the name of the sample
   */
  async call(method, path, body) {
    const headers = { cookie: this.cookiesOf(API) };
    if (method !== 'GET') {
      headers[this.csrf.headerName] = this.csrf.token;
      headers['content-type'] = 'application/json';
    }
    const at = Date.now();
    const start = performance.now();
    const response = await fetch(API + path, {
      method,
      headers,
      body: body && JSON.stringify(body),
      signal: AbortSignal.timeout(TIME_LIMIT_MS),
    });
    const text = await response.text();
    const ms = performance.now() - start;
    const route = `${method} ${path.replace(/[0-9a-f]{8}-[0-9a-f-]{27}/g, '{id}')}`;
    this.samples.add('http', { at, route, status: response.status, ms });
    if (!response.ok) {
      throw new Error(`${route} respondeu ${response.status} ${text.slice(0, 300)}`);
    }
    return text ? JSON.parse(text) : null;
  }

  async connect(onLost) {
    const socket = new WebSocket(`${APP.replace('http', 'ws')}/ws`, {
      protocols: ['v12.stomp'],
      headers: { Cookie: this.cookiesOf(API), Origin: APP },
    });
    this.socket = socket;
    await new Promise((connected, failed) => {
      const limit = setTimeout(() => failed(new Error('O WebSocket não conectou a tempo.')), TIME_LIMIT_MS);
      socket.onopen = () =>
        socket.send(
          encodeFrame('CONNECT', {
            'accept-version': '1.2',
            host: 'web',
            'heart-beat': `${HEARTBEAT_MS},${HEARTBEAT_MS}`,
            [this.csrf.headerName]: this.csrf.token,
          }),
        );
      socket.onmessage = ({ data }) => {
        const frame = decodeFrame(data);
        if (frame?.command === 'CONNECTED') {
          clearTimeout(limit);
          connected();
        } else if (frame?.command === 'MESSAGE') {
          this.handlers.get(frame.headers.destination)?.(JSON.parse(frame.body));
        } else if (frame?.command === 'ERROR') {
          this.lost(socket, onLost, `ERROR ${frame.headers.message}`);
        }
      };
      socket.onerror = () => failed(new Error('O WebSocket foi recusado.'));
      socket.onclose = ({ code }) => this.lost(socket, onLost, `fechamento ${code}`);
    });
    this.heartbeat = setInterval(() => socket.send('\n'), HEARTBEAT_MS);
  }

  /** The end of a connection closed on purpose may only arrive after the next one is open. */
  lost(socket, onLost, reason) {
    if (this.socket === socket) {
      this.disconnect();
      onLost(new Error(`A conexão de ${this.username} caiu: ${reason}`));
    }
  }

  subscribe(destination, handler) {
    this.handlers.set(destination, handler);
    this.socket.send(encodeFrame('SUBSCRIBE', { id: destination, destination }));
  }

  unsubscribe(destination) {
    this.handlers.delete(destination);
    this.socket.send(encodeFrame('UNSUBSCRIBE', { id: destination }));
  }

  disconnect() {
    const { socket } = this;
    this.socket = null;
    clearInterval(this.heartbeat);
    socket?.close();
  }
}
