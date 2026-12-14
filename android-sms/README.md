# Pasarela SMS privada

La pasarela usa un Android dedicado con SIM. Desde Amigo Secreto, el organizador puede poner los sobres pendientes en la cola y consultar su estado. Solo hay un lote activo a la vez.

## Compilar e instalar

Desde la raíz del repositorio, ejecuta `powershell -ExecutionPolicy Bypass -File android-sms/build.ps1` con un JDK 21, Android SDK 36 y Build Tools 36.0.0. El APK de prueba firmado queda en `.android-sms/amigo-secreto-sms.apk`. Puedes instalarlo en el teléfono de pruebas con `adb install -r .android-sms/amigo-secreto-sms.apk`.

## Activar

1. Genera dos claves aleatorias diferentes. Puedes ejecutar dos veces `node -p "require('node:crypto').randomBytes(32).toString('base64url')"`.
2. Añade `SMS_ORGANIZER_KEY` y `SMS_GATEWAY_KEY` en Netlify, con alcance para Functions, y vuelve a desplegar. Guarda la primera para quien organiza y escribe la segunda solo en el Android. La opción de SMS aparece cuando ambas están configuradas.
3. Configura la SIM predeterminada para SMS en Android. Abre la app auxiliar, concede permiso de SMS, pulsa **Activar pasarela** y deja la pantalla abierta.
4. Crea un sorteo de prueba, abre **Enviar por SMS** en la lista de sobres y usa la clave del organizador para enviar a dos números que controles.

**Enviado** significa que Android confirmó el envío. Si se pierde la confirmación, el SMS queda **sin confirmar** y debes comprobarlo en el teléfono antes de reenviarlo. **Reintentar SMS fallidos** solo vuelve a poner en cola los fallos confirmados. Los pendientes vencen después de 24 horas o cuando caduca el primer sobre del lote.

Los SMS salen desde el número de la SIM. El plan del operador determina los cargos. El servidor usa los números únicamente para procesar la cola del organizador y los elimina de las entradas al confirmar el envío, perder la confirmación o comprobar el vencimiento. Las claves no se guardan en el navegador ni en la app auxiliar.
