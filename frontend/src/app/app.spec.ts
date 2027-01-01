import { TestBed } from '@angular/core/testing';
import { AppHarness } from './testing/app-harness';
import { ME, ROOM_ID } from './testing/fixtures';

describe('App', () => {
  let app: AppHarness;

  beforeEach(() => (app = new AppHarness()));
  afterEach(() => app.destroy());

  it('offers the login to a visitor', async () => {
    app.refuseSession();
    await app.open('/');

    expect(document.title).toBe('Loop Arena');
    expect(app.find('main h1').textContent).toBe('Loop Arena');
    expect(app.find('main a.primary').getAttribute('href')).toBe('/oauth2/authorization/keycloak');
    expect(app.page.querySelector('nav')).toBeNull();
  });

  it('explains a login that failed', async () => {
    app.refuseSession();
    await app.open('/?login=failed');

    expect(app.find('[role=alert]').textContent).toContain('Não foi possível entrar');
  });

  it('lets the player try again when the server does not answer', async () => {
    app.http.expectOne('/api/v1/auth/me').error(new ProgressEvent('error'));
    await app.open('/');
    expect(app.text).toContain('Não foi possível falar com o servidor');

    await app.click('Tentar novamente');
    app.signIn();
    await app.settle();

    expect(app.find('main a.primary').textContent).toBe('Jogar');
  });

  it('asks for the login before a protected page and comes back to it afterwards', async () => {
    app.refuseSession();
    await app.open(`/salas/${ROOM_ID}#convite=abc`);
    expect(app.path).toBe('/?login=required');
    expect(app.text).toContain('Entre para continuar');

    // The login leaves the page; the server brings the browser back to "/".
    const saved = Object.entries(sessionStorage) as [string, string][];
    app.destroy();
    saved.forEach(([key, value]) => sessionStorage.setItem(key, value));
    TestBed.resetTestingModule();
    app = new AppHarness();
    app.signIn();
    await app.open('/');

    expect(app.path).toBe(`/salas/${ROOM_ID}#convite=abc`);
    expect(sessionStorage.length).toBe(0);
  });

  it('logs out with the CSRF token of the session', async () => {
    app.signIn();
    await app.open('/');
    expect(app.find('nav').textContent).toContain(ME.displayName);

    await app.click('Sair');
    await app.answerCsrf();
    const logout = await app.answer('POST', '/api/v1/auth/logout', null);

    expect(logout.request.headers.get('X-CSRF-TOKEN')).toBe('csrf-1');
    expect(app.page.querySelector('nav')).toBeNull();
    expect(app.text).toContain('Entrar para jogar');
  });

  it('keeps the player signed in when the logout fails', async () => {
    app.signIn();
    await app.open('/');
    await app.click('Sair');
    await app.answerCsrf();

    app.refuse(await app.request('POST', '/api/v1/auth/logout'), 500, 'INTERNAL_ERROR');
    await app.settle();

    expect(app.find('[role=alert]').textContent).toContain('Não foi possível sair');
    expect(app.find('nav').textContent).toContain(ME.displayName);
  });

  it('returns to the login when the session expires', async () => {
    app.signIn();
    await app.open('/salas');
    app.refuse(await app.request('GET', '/api/v1/rooms'), 401, 'UNAUTHENTICATED');
    await app.settle();

    expect(app.path).toBe('/?login=expired');
    expect(app.text).toContain('Sua sessão terminou');
  });

  it('changes the public name, renewing a CSRF token the server refused', async () => {
    app.signIn();
    await app.open('/perfil');
    app.find<HTMLInputElement>('#display-name').value = 'Ana';

    await app.click('Salvar nome');
    await app.answerCsrf('old');
    app.refuse(await app.request('PATCH', '/api/v1/players/me'), 403, 'CSRF_INVALID');
    await app.answerCsrf('new');
    const saved = await app.answer('PATCH', '/api/v1/players/me', {
      id: ME.playerId,
      displayName: 'Ana',
    });

    expect(saved.request.headers.get('X-CSRF-TOKEN')).toBe('new');
    expect(saved.request.body).toEqual({ displayName: 'Ana' });
    expect(app.text).toContain('Nome salvo');
    expect(app.find('nav').textContent).toContain('Ana');
  });

  it('shows why the server refused a name', async () => {
    app.signIn();
    await app.open('/perfil');
    await app.click('Salvar nome');
    await app.answerCsrf();
    app.refuse(await app.request('PATCH', '/api/v1/players/me'), 400, 'INVALID_PARAMETER');
    await app.settle();

    expect(app.find('[role=alert]').textContent).toContain('Recusado: INVALID_PARAMETER');
  });

  it('shows the not-found page for an unknown address', async () => {
    app.refuseSession();
    await app.open('/sala/inexistente');

    expect(document.title).toBe('Página não encontrada · Loop Arena');
    expect(app.find('main h1').textContent).toBe('Página não encontrada');
  });

  it.each(['main a', 'header a'])('returns home through the "%s" link', async (link) => {
    app.refuseSession();
    await app.open('/sala/inexistente');

    app.find(link).click();
    await app.settle();

    expect(app.path).toBe('/');
    expect(app.find('main h1').textContent).toBe('Loop Arena');
  });

  it('names the brand link for screen readers', () => {
    expect(app.find('header a').getAttribute('aria-label')).toBe('Loop Arena, página inicial');
    expect(app.find('header img').getAttribute('alt')).toBe('');
  });

  it('skips to the content without leaving the current page', async () => {
    app.refuseSession();
    await app.open('/sala/inexistente');
    const click = new MouseEvent('click', { bubbles: true, cancelable: true });

    app.find('.skip-link').dispatchEvent(click);

    expect(document.activeElement).toBe(app.find('main'));
    expect(click.defaultPrevented).toBe(true);
    expect(app.path).toBe('/sala/inexistente');
  });
});
