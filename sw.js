// Estrade : garde la page et ses bibliothèques pour qu'elle s'ouvre même sans Internet.
// Les modèles d'IA sont gardés à part par leurs bibliothèques (cache du navigateur).
const CACHE = 'estrade-v14';
const SHELL = ['./', './index.html', './manifest.webmanifest', './icon.svg', './icon-192.png', './icon-512.png'];
const LIBS = /^https:\/\/(cdn\.jsdelivr\.net|esm\.run)\//;

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(SHELL)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(keys => Promise.all(keys.filter(k => k.startsWith('estrade-') && k !== CACHE).map(k => caches.delete(k))))
    .then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin === location.origin) {
    // Le réseau d'abord (pour les mises à jour), la copie gardée si on est hors ligne.
    e.respondWith(fetch(req).then(res => {
      if (res.ok) { const copy = res.clone(); caches.open(CACHE).then(c => c.put(req, copy)); }
      return res;
    }).catch(() => caches.match(req).then(r => r || caches.match('./index.html'))));
  } else if (LIBS.test(req.url) && !/\.(wasm|onnx|bin)(\?|$)/.test(url.pathname)) {
    // Bibliothèques en version fixe : la copie gardée d'abord.
    e.respondWith(caches.match(req).then(hit => hit || fetch(req).then(res => {
      if (res.ok) { const copy = res.clone(); caches.open(CACHE).then(c => c.put(req, copy)); }
      return res;
    })));
  }
});
