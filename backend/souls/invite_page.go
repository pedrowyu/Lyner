package souls

import "net/http"

// The invitation stays in the URL fragment; it is never sent to this endpoint.
func invitePage(w http.ResponseWriter, r *http.Request) {
    w.Header().Set("Content-Type", "text/html; charset=utf-8")
    w.Header().Set("Cache-Control", "no-store")
    w.Header().Set("Referrer-Policy", "no-referrer")
    w.Header().Set("X-Content-Type-Options", "nosniff")
    w.Header().Set("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'")
    _, _ = w.Write([]byte(`<!doctype html><html lang="pt-BR"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Lyner Souls</title><style>body{background:#100a18;color:#e9d5ff;font:18px system-ui;margin:0;display:grid;place-items:center;min-height:100vh}main{max-width:360px;padding:28px}h1{font-size:64px;margin:0}a{display:block;background:#d8b4fe;color:#21112d;text-align:center;border-radius:40px;padding:16px;text-decoration:none;font-weight:bold}p{line-height:1.5}</style><main><h1>souls.</h1><h2>Duas almas. Uma frequência.</h2><p>Abra o Lyner para aceitar este convite privado. Você escolhe se deseja compartilhar seu perfil musical.</p><a id="open" hidden>Abrir Lyner</a><p id="message">Se o aplicativo não abrir, copie este link e cole na tela Souls do Lyner.</p></main><script>const secret=location.hash.slice(1);if(/^[a-f0-9]{64}$/.test(secret)&&location.protocol==="https:"){const a=document.getElementById("open");a.href="bitchord://souls?server="+encodeURIComponent(location.origin)+"#"+secret;a.hidden=false}else{document.getElementById("message").textContent="Convite inválido.";}</script></html>`))
}
