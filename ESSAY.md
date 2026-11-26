I use a separate keyboard and mouse with my laptop, even in cafés and libraries. When I step outside for a call, I have to decide whether to pack everything up for a few minutes. My phone comes with me, so I built Gardavo to tell me if someone plugged in or unplugged anything while I was away.

I’m Abderrahmane Khbabez, a final-year computer science student at the National School of Applied Sciences in Berrechid, Morocco. I build backends using Java and Spring, and web frontends using TypeScript and React. Outside web development, I compete in programming contests and write about Linux internals at blog.4bderrahmane.com.

In Gardavo, either device can watch the other after pairing by QR code. When I arm the laptop, it records what’s plugged in. If somebody pulls the charger or disconnects my mouse, my phone gets an alert while the laptop waits a few seconds for my PIN before sounding its siren. But what if the laptop goes offline before it can say anything? I made it send a regular heartbeat so the phone can raise an alarm on its own when it stops.

Knowing Java helped me pick up Kotlin, and React made Compose Multiplatform’s declarative screens feel familiar. With Kotlin Multiplatform, about 85 percent of the app’s Kotlin is common code: the guard and watcher logic, screens, protocol, encryption and even the QR code encoder. Only thin adapters differ: OSHI lists USB devices on desktop, and CameraX drives the code scanner on Android.

Ktor WebSockets carry alerts between the devices. Some café networks block direct connections, so I built a Kotlin/JVM relay that both devices can reach. With cryptography-kotlin, the phone and laptop authenticate each other and encrypt their messages with AES-256-GCM. Even through the relay, only the paired devices can read them.
