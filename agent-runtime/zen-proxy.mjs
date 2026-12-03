// OpenCode Zen transport proxy.
//
// Zen's free tier only answers the transport the official client uses: a Bun
// runtime terminating TLS with BoringSSL. The client cannot present that
// ClientHello itself, so model traffic is posted to this loopback listener and
// re-issued by Bun's own fetch.
//
// Every request is forwarded verbatim — method, path, headers, body — and the
// response streams straight back, including error bodies.
const upstream = (process.env.AIBOT_ZEN_UPSTREAM ?? 'https://opencode.ai/inference/openai').replace(/\/+$/, '');
const port = Number(process.env.AIBOT_ZEN_PROXY_PORT ?? 0);

export async function startZenProxy() {
  const server = Bun.serve({
    hostname: '127.0.0.1',
    port,
    // Model turns are long-lived SSE streams; the default idle timeout would cut them.
    idleTimeout: 255,
    maxRequestBodySize: 64 * 1024 * 1024,
    async fetch(request) {
      const incoming = new URL(request.url);
      const target = upstream + incoming.pathname + incoming.search;

      const headers = new Headers();
      for (const [name, value] of request.headers) {
        // Fetch computes these from the forwarded body and the target.
        if (name === 'host' || name === 'content-length') continue;
        headers.set(name, value);
      }

      const body = request.method === 'GET' || request.method === 'HEAD' ? undefined : await request.arrayBuffer();
      let response;
      try {
        response = await fetch(target, { method: request.method, headers, body, redirect: 'manual' });
      } catch (error) {
        return new Response(JSON.stringify({ error: { message: String(error), type: 'ProxyTransportError' } }), {
          status: 502,
          headers: { 'content-type': 'application/json' },
        });
      }
      // Bun decodes a compressed body and drops the encoding header, so the
      // Java side receives a plain response and never decodes twice.
      return new Response(response.body, {
        status: response.status,
        statusText: response.statusText,
        headers: response.headers,
      });
    },
  });
  console.log(`ZEN_PROXY_READY ${server.port}`);
  await new Promise(() => {});
}
