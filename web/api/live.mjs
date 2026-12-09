// Pasarela de canales en vivo. El servidor redirige cada canal a una dirección http://, y una página
// https no puede abrir contenido http (el navegador lo bloquea). Esta función abre el canal desde
// Vercel y lo entrega por https, tal cual llega, sin guardarlo.
// Solo acepta direcciones de canales en vivo (/live/usuario/clave/número.ts).

export async function GET(request) {
  const target = new URL(request.url).searchParams.get("u") || "";
  let t;
  try { t = new URL(target); } catch { return new Response("dirección inválida", { status: 400 }); }
  if (!/^https?:$/.test(t.protocol) || !/^\/live\/[^/]+\/[^/]+\/\d+\.ts$/.test(t.pathname)) {
    return new Response("solo canales en vivo", { status: 400 });
  }
  let upstream;
  try {
    upstream = await fetch(t, { redirect: "follow", signal: request.signal, headers: { "User-Agent": "VLC/3.0.20 LibVLC/3.0.20" } });
  } catch (e) {
    return new Response("no se pudo abrir el canal", { status: 502 });
  }
  return new Response(upstream.body, {
    status: upstream.status,
    headers: { "Content-Type": "video/mp2t", "Cache-Control": "no-store", "Access-Control-Allow-Origin": "*" },
  });
}
