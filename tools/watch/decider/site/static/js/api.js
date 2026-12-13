// JSON API client: adds the CSRF token to POSTs and sends the person to the login page when the session ends.

const csrf = () => document.body.dataset.csrf;

async function handle(res) {
  if (res.status === 401) {
    location.href = "/login?next=" + encodeURIComponent(location.pathname);
    throw new Error("Sessie verlopen");
  }
  let data = null;
  try { data = await res.json(); } catch { /* empty body */ }
  if (!res.ok) throw new Error((data && data.error) || `Fout ${res.status}`);
  return data;
}

export async function get(path, params) {
  const q = params ? "?" + new URLSearchParams(Object.entries(params).filter(([, v]) => v !== undefined && v !== null && v !== "")) : "";
  return handle(await fetch(path + q, { credentials: "same-origin", headers: { Accept: "application/json" } }));
}

export async function post(path, body = {}) {
  return handle(await fetch(path, {
    method: "POST", credentials: "same-origin",
    headers: { "Content-Type": "application/json", Accept: "application/json", "X-CSRF": csrf() },
    body: JSON.stringify(body),
  }));
}
