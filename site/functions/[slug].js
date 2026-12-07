// lyner.pages.dev/@handle is a listener's profile page: served as
// /perfil.html, which reads the handle from the address and asks the API.
// Every other single-segment address falls through to the static site.
export async function onRequest(context) {
  const slug = context.params.slug ?? "";
  if (!slug.startsWith("@")) return context.next();
  const url = new URL(context.request.url);
  url.pathname = "/perfil.html";
  return context.env.ASSETS.fetch(new Request(url.toString(), context.request));
}
