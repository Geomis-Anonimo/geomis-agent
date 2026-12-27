/* Service worker do Geomis: só notificações push. Não guarda páginas nem dados em cache. */
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (event) => event.waitUntil(self.clients.claim()));

self.addEventListener("push", (event) => {
  let data = { title: "Geomis", body: "", url: "/" };
  try {
    data = { ...data, ...event.data.json() };
  } catch (e) {
    data.body = event.data ? event.data.text() : "";
  }
  // Só caminhos do próprio painel: uma notificação nunca abre site de fora
  const url = typeof data.url === "string" && data.url.startsWith("/") && !data.url.startsWith("//") ? data.url : "/";
  event.waitUntil(
    Promise.all([
      self.registration.showNotification(String(data.title).slice(0, 120), {
        body: String(data.body).slice(0, 1500),
        icon: "/icons/icon-192.png",
        // Ícone da barra de status: o Android usa só a transparência (silhueta branca)
        badge: "/icons/badge-96.png",
        data: { url },
      }),
      // Painel aberto: atualiza o sininho na hora
      self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((list) => list.forEach((c) => c.postMessage("geomis:push"))),
    ]),
  );
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const url = event.notification.data && event.notification.data.url ? event.notification.data.url : "/";
  event.waitUntil(
    self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((list) => {
      for (const c of list) {
        if ("focus" in c) {
          c.navigate(url);
          return c.focus();
        }
      }
      return self.clients.openWindow(url);
    }),
  );
});
