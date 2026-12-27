# Hydra Social para Velocity

Fork de [Elytrium/LimboAuth-SocialAddon](https://github.com/Elytrium/LimboAuth-SocialAddon) bajo AGPL-3.0. Permite vincular Discord y correo por separado, recuperar contraseñas locales y enviar newsletters a quienes hayan aceptado recibirlas. Java usa OAuth2 con `identify` y Bedrock usa interacciones firmadas de Discord y formularios de Floodgate. No requiere bot, intents, acceso a miembros ni correo de Discord.

## Instalación

1. Compila con JDK 17 o 21 mediante `bash gradlew clean build`. Gradle comprueba los SHA-256 de los JAR oficiales de LimboAuth 1.1.14 y LimboAPI 1.1.26 usados al compilar. El JAR del addon queda en `build/libs/`.
2. Prueba en un proxy de desarrollo con ambas dependencias. Floodgate es opcional. Instala solo una versión de SocialAddon. Haz copia de la base antes de migrar.
3. En [Discord Developer Portal](https://discord.com/developers/applications), crea una aplicación y registra la redirección exacta `https://cuentas.example.org/discord/callback`. Sustituye el dominio de ejemplo en todos los pasos.
4. Configura las variables de entorno del proceso de Velocity. Guarda los secretos fuera del repositorio. Activa al menos uno de los dos canales.
5. Publica el puerto local detrás de un proxy HTTPS en un dominio dedicado. Conserva la cabecera Origin, desactiva el registro de parámetros y cuerpos, limita solicitudes por IP y configura tiempos de espera. Reinicia Velocity después de cambiar la configuración o la conexión a la base de LimboAuth.

| Variable | Valor |
| --- | --- |
| SOCIAL_URL | Origen público HTTPS sin barra final, por ejemplo `https://cuentas.example.org` |
| SOCIAL_PORT | Puerto de escucha en 127.0.0.1, por defecto 8765 |
| SOCIAL_DISCORD_ID | Application ID |
| SOCIAL_DISCORD_SECRET | OAuth2 client secret |
| SOCIAL_DISCORD_PUBLIC_KEY | Public Key de la aplicación para verificar interacciones de Bedrock, 64 caracteres hexadecimales |
| SOCIAL_DISCORD_GUILD_ID | ID numérico del servidor de Discord de HydraCraft |
| SOCIAL_SMTP_HOST | Servidor de correo con STARTTLS obligatorio |
| SOCIAL_SMTP_PORT | 587 por defecto |
| SOCIAL_SMTP_USER, SOCIAL_SMTP_PASSWORD | Credenciales SMTP |
| SOCIAL_SMTP_FROM | Dirección remitente autorizada |

Ejemplo de Nginx dentro del servidor HTTPS. Define la zona en el bloque http mediante `limit_req_zone $binary_remote_addr zone=accounts:10m rate=2r/s;`.

```nginx
location = /discord/interactions {
    access_log off;
    client_max_body_size 64k;
    proxy_set_header Host $host;
    proxy_pass http://127.0.0.1:8765;
}

location / {
    access_log off;
    limit_req zone=accounts burst=12 nodelay;
    client_max_body_size 4k;
    proxy_set_header Host $host;
    proxy_pass http://127.0.0.1:8765;
}
```

## Discord para Bedrock

1. Abre tu app en [Discord Developer Portal](https://discord.com/developers/applications). Copia Application ID y Public Key desde General Information. Conserva el Client Secret y la redirección OAuth2 de Java. Activa el modo desarrollador en Discord y copia el ID del servidor desde su menú.
2. En Installation activa Guild Install y selecciona el scope `applications.commands` para esa instalación. Autoriza la aplicación en el servidor mediante su Install Link. No necesita el scope bot, tokens de bot, Gateway ni intents privilegiados.
3. Configura las variables anteriores, instala el JAR con Floodgate en Velocity y reinicia el proxy. Publica el endpoint por HTTPS. El proxy inverso debe conservar el cuerpo original y las cabeceras `X-Signature-Ed25519` y `X-Signature-Timestamp`. No apliques desafíos web en esa ruta. Sincroniza el reloj del servidor.
4. En General Information guarda `https://cuentas.example.org/discord/interactions` en Interactions Endpoint URL, sustituyendo el origen por SOCIAL_URL. Discord valida el endpoint al guardarlo. No uses la URL del callback OAuth2 ni la de Webhook Events. Si otra integración ya recibe interacciones en esa app, coordina un único receptor antes de cambiarla.
5. Ejecuta `socialdiscord registrar` en la consola de Velocity una vez. Usa el flujo client credentials con `applications.commands.update` y crea o actualiza solo el comando de servidor `/vincular` de esa app. Comprueba en la consola que se registró. Los jugadores necesitan permiso para usar comandos de aplicaciones en el canal.
6. Prueba con un jugador real de Floodgate. Genera un código, desconecta Minecraft y confirma en Discord. Vuelve al mismo proxy antes de que pasen diez minutos y comprueba que la vinculación solo se guarda tras confirmar en Minecraft.

Ver [comandos de Discord](https://docs.discord.com/developers/interactions/application-commands) e [interacciones HTTP](https://docs.discord.com/developers/interactions/overview).

## Jugadores

- En Java usa `/vincular` o `/email` una vez conectado al servidor. Abre el enlace privado del chat y mantén la sesión abierta. El enlace caduca en diez minutos.
- En Bedrock usa `/vincular` y elige Discord. En el servidor de Discord selecciona `/vincular` e introduce las ocho cifras en la opción `codigo`. Confirma el nick en la respuesta privada. Vuelve a Minecraft y confirma el usuario e ID de Discord. Si se cierra el formulario, usa `/vincular` otra vez.
- En Bedrock `/email` abre el formulario de correo. Introduce el código recibido en ese mismo menú, con un máximo de cinco intentos. `/newsletter` abre un interruptor de suscripción. Desde `/vincular` también puedes desvincular cuentas.
- Los códigos de Bedrock y las confirmaciones pendientes sobreviven a la desconexión hasta diez minutos desde la emisión original. Reabrir el formulario no amplía el plazo. Se comprueban UUID, XUID y nombre. Un reinicio o un cambio de proxy pierde las solicitudes pendientes.
- Autoriza Discord o verifica el correo recibido. Comprueba en Minecraft el usuario de Discord e ID o el correo completo y confirma solo si los reconoces. Cada destino puede pertenecer a un único nick dentro de una instancia.
- Usa `/desvincular discord confirmar` o `/desvincular email confirmar`. Quitar el correo también cancela las newsletters. Quitar Discord conserva el correo.
- Escribe `/recuperar` sin argumentos dentro del limbo de login o registro. El comando muestra un enlace clicable para Java. Floodgate queda fuera de esta integración. También puedes visitar `/recuperar` en el dominio web. El comando requiere `SOCIAL_URL` y el portal activo. No envía correos automáticamente ni cambia el tiempo disponible para iniciar sesión. Introduce el nick y el correo verificado o autoriza el mismo ID de Discord. Al cambiar la contraseña se invalida la caché y se desconecta al jugador. El flujo conserva el 2FA de LimboAuth. Las cuentas sin contraseña local se recuperan con su proveedor original.
- `/newsletter` consulta el estado. `/newsletter alta` acepta novedades y ofertas por email. `/newsletter baja` cancela sin perder la recuperación. Verificar el correo no implica suscribirse.

## Campañas

Crea `plugins/limboauth-social-addon/newsletter.txt` en UTF-8. La primera línea es el asunto y el resto es texto plano. Desde la consola de Velocity, `socialnews enviar confirmar` envía una copia individual por suscriptor a un máximo aproximado de dos por segundo. Cada envío incluye un enlace de baja con confirmación, válido durante 180 días. La consola informa de los totales. No repitas el comando a ciegas si se interrumpe el proceso, ya que cada ejecución empieza desde el principio.

## Datos y migración

- El addon conserva la clave histórica `SOCIAL.LOWERCASENICKNAME`. Los cambios de nick y la reutilización de nombres requieren revisar o migrar la vinculación antes de reasignar una cuenta. Despliega en un solo proxy. Las solicitudes pendientes se guardan en memoria en ese proxy.
- Añade `EMAIL`, `EMAIL_VERIFIED`, `EMAIL_VERIFIED_AT`, `NEWSLETTER_ENABLED`, `NEWSLETTER_CONSENT_AT` y `DISCORD_LINKED_AT`. Las fechas se guardan en milisegundos Unix. `SOCIAL_TOKENS` almacena resúmenes SHA-256 de los tokens, finalidad, destino y caducidad. Protege esta base porque contiene datos personales. No se eliminan columnas antiguas.
- `legacy/` conserva fuentes históricas de referencia, fuera de la compilación. No se incluyen los botones del bot, gestión de roles, 2FA social ni notificaciones del bot. Antes de migrar, revisa `BLOCKED` y `TOTP_ENABLED`. Las cuentas con esas protecciones heredadas quedan bloqueadas hasta revisión. Si la comprobación de bloqueo falla, el addon deniega el acceso. Prueba antes en un entorno aislado.
- Comprueba en desarrollo los flujos de Java, premium, Floodgate, SMTP, OAuth2 y la recuperación con tu configuración real. Las pruebas automatizadas usan SQLite y HTTP local, sin contactar con Discord ni enviar correos.
