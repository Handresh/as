# Amigo Secreto (PWA 100% anónima por WhatsApp)

Aplicación web instalable en celular (**PWA**) para organizar sorteos de Amigo Secreto mediante **enlaces secretos cifrados** compartidos por WhatsApp, sin servidores, sin base de datos y sin historial.

## Cómo funciona
1. Agrega los participantes (nombre y número de WhatsApp) manualmente o desde tus contactos en Android.
2. Presiona **Sortear y crear enlaces secretos**: la app sortea aleatoriamente sin auto-asignaciones y cifra el resultado de cada persona con **AES-GCM** dentro del fragmento `#s=...` del enlace.
3. Toca **Abrir WhatsApp** junto a cada participante. Después de enviar el mensaje, vuelve a la app y pulsa **Marcar como enviado**.
4. Cada participante abre su enlace en su celular, confirma su nombre y descubre su Amigo Secreto.

## Privacidad y anonimato
- **Cero servidor y cero base de datos**: el fragmento `#s=...` nunca se envía a ningún servidor ni queda en logs.
- **Recuperación al recargar**. La app guarda el borrador y los sobres pendientes en el almacenamiento de sesión de la pestaña. Borra esa copia al marcar todos los sobres como enviados o al iniciar otro sorteo.
- **Historial de sorteos**. El anfitrión puede reenviar los enlaces originales desde el mismo navegador y sitio. Los sobres vencen a los 14 días. El historial guarda nombres, números y enlaces en el navegador durante ese plazo. Los PIN y las asignaciones quedan fuera del historial.
- **Sin límites de Meta**: no requiere tokens, plantillas ni ventana de 24 horas; funciona con cualquier contacto de WhatsApp y también sin conexión para crear el sorteo.

## Despliegue en Netlify

El archivo `netlify.toml` publica `dist/` y ejecuta `node scripts/generate-icons.mjs` para generar automáticamente los íconos PNG de la PWA (`192x192`, `512x512`, `maskable` y `180x180` para iOS).

## Envío por SMS

La [pasarela privada para Android](android-sms/README.md) permite enviar todos los sobres pendientes desde una SIM. La opción se habilita al configurar las claves del organizador y del dispositivo en Netlify.

## Cómo instalar la PWA en tu celular

- **Android (Chrome)**: abre la URL de Netlify y toca **Instalar app** (o menú `⋮` → *Instalar aplicación*).
- **iPhone (Safari)**: abre la URL de Netlify → toca **Compartir** → **Agregar a inicio**.
