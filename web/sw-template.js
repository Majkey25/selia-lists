const root=self.registration.scope,prefix='selia-lists:'+root+':',cacheName=prefix+'__HASH__';
const files=/*__FILES__*/[], urls=files.map(f=>new URL(f,root).href),known=new Set(urls);
self.addEventListener('install',e=>e.waitUntil((async()=>{const c=await caches.open(cacheName);for(let i=0;i<urls.length;i+=12)await c.addAll(urls.slice(i,i+12));})()));
self.addEventListener('activate',e=>e.waitUntil((async()=>{for(const n of await caches.keys())if(n.startsWith(prefix)&&n!==cacheName)await caches.delete(n);await self.clients.claim()})()));
self.addEventListener('fetch',e=>{if(e.request.method!=='GET')return;let url=e.request.url;if(e.request.mode==='navigate'&&(url===root||url===root+'index.html'))url=new URL('index.html',root).href;if(!known.has(url))return;e.respondWith((async()=>{const c=await caches.open(cacheName);return (await c.match(url))||fetch(e.request)})())});

