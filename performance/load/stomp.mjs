const ESCAPES = { '\\n': '\n', '\\r': '\r', '\\c': ':', '\\\\': '\\' };

export function encodeFrame(command, headers) {
  const lines = Object.entries(headers).map(([name, value]) => `${name}:${value}`);
  return `${command}\n${lines.join('\n')}\n\n\0`;
}

/** The server sends one frame per message. Null for a heartbeat. */
export function decodeFrame(text) {
  const start = text.search(/[^\r\n]/);
  if (start < 0) {
    return null;
  }
  const end = text.indexOf('\n\n', start);
  const [command, ...lines] = text.slice(start, end).split('\n');
  const headers = {};
  for (const line of lines) {
    const colon = line.indexOf(':');
    // The first of repeated headers is the valid one.
    headers[unescape(line.slice(0, colon))] ??= unescape(line.slice(colon + 1));
  }
  return { command, headers, body: text.slice(end + 2, text.lastIndexOf('\0')) };
}

function unescape(text) {
  return text.replace(/\\[nrc\\]/g, (escape) => ESCAPES[escape]);
}
