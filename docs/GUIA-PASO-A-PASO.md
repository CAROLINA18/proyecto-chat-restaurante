# Guía paso a paso para poner en funcionamiento KEVIN'S PIZZA

Esta guía configura el servicio de pedidos, WhatsApp Cloud API y la aplicación administrativa Android.

## 1. Lo que necesita

- Un computador Windows que permanezca encendido durante el horario del negocio.
- Internet estable.
- Un teléfono Android para la administración.
- JDK 21.
- Una cuenta de Meta Business y un número habilitado para WhatsApp Cloud API.
- Una dirección HTTPS pública para el webhook. Puede usar un dominio propio o un túnel HTTPS.

El servicio guarda todo en `data/orders.db`. Las capturas Nequi quedan en `data/receipts`. Haga copia de esa carpeta.

## 2. Configurar productos

Abra `server/config/catalog.json`. Cada producto tiene:

```json
{ "code": "1", "name": "Pizza personal", "priceCents": 1800000, "aliases": ["pizza personal", "pizzas personales", "personal"] }
```

`priceCents` está expresado en centavos: `$18.000 COP` se escribe como `1800000`. `code` es solamente un identificador interno y no se muestra al cliente. En `aliases` escriba las formas naturales con las que el cliente podría mencionar el producto.

## 3. Configurar barrios y domicilios

Abra `server/config/delivery-zones.json`:

```json
{ "neighborhood": "Centro", "feeCents": 500000 }
```

Esto representa un domicilio de `$5.000 COP`. Escriba los nombres tal como espera que los clientes los escriban en WhatsApp.

## 4. Crear la configuración privada

Desde PowerShell, en la carpeta del proyecto:

```powershell
Copy-Item .env.example .env
notepad .env
```

Cambie obligatoriamente:

- `ADMIN_API_KEY`: una clave larga que se introducirá también en la app Android.
- `WHATSAPP_PHONE_NUMBER_ID`.
- `WHATSAPP_ACCESS_TOKEN`.
- `WHATSAPP_APP_SECRET`: el secreto de la aplicación de Meta, usado para impedir webhooks falsos.
- `WHATSAPP_VERIFY_TOKEN`: una frase secreta elegida por usted.

No comparta ni envíe el archivo `.env` por WhatsApp.

## 5. Configurar Meta WhatsApp Cloud API

1. Entre a Meta for Developers y cree una aplicación de tipo negocio.
2. Agregue el producto WhatsApp.
3. Vincule o registre el número del negocio.
4. Obtenga el identificador del número (`Phone Number ID`).
5. Cree un token permanente de usuario del sistema con permiso `whatsapp_business_messaging`.
6. Copie también el `App Secret` desde la configuración básica de la aplicación.
7. Coloque esos valores en `.env`.
8. Publique el puerto 8080 del computador mediante HTTPS.
9. En Webhooks de WhatsApp configure:
   - URL: `https://SU-DOMINIO/webhooks/whatsapp`
   - Token: el mismo valor de `WHATSAPP_VERIFY_TOKEN`.
10. Suscriba el campo `messages` de la cuenta de WhatsApp Business.

El webhook debe ser HTTPS y accesible mientras el negocio recibe pedidos.

### Dominio HTTPS gratuito para pruebas

El proyecto incluye Cloudflare Quick Tunnel. Con el servicio abierto, ejecute en otra terminal:

```powershell
.\scripts\start-free-tunnel.ps1
```

El comando imprime `DOMINIO`, `HEALTH` y `WEBHOOK`. Copie el valor de `WEBHOOK` en Meta. Esta opción no requiere una cuenta ni comprar dominio, pero es exclusivamente para pruebas: la dirección cambia al reiniciar el túnel y no tiene garantía de disponibilidad. Si cambia, actualice la URL del webhook en Meta.

### Dominio gratuito estable configurado

Esta instalación tiene asignado el dominio de desarrollo de ngrok:

```text
https://refinery-splurge-catchable.ngrok-free.dev
```

Con el servicio abierto, inicie el túnel estable en otra terminal:

```powershell
.\scripts\start-stable-tunnel.ps1
```

Configure en Meta este webhook:

```text
https://refinery-splurge-catchable.ngrok-free.dev/webhooks/whatsapp
```

La autenticación de ngrok se guarda en `.runtime/ngrok.yml`, está ignorada por Git y no debe compartirse. El plan gratuito está sujeto a los límites vigentes de ngrok.

## 6. Crear las plantillas de notificación

En WhatsApp Manager cree tres plantillas de categoría **Utility**, idioma `Spanish (Colombia)`:

### `pedido_listo_recoger`

```text
Tu pedido {{1}} está listo. Puedes recogerlo en KEVIN'S PIZZA.
```

### `pedido_en_domicilio`

```text
Tu pedido {{1}} salió a domicilio.
```

### `pedido_entregado`

```text
Confirmamos la entrega de tu pedido {{1}}. Gracias por comprar en KEVIN'S PIZZA.
```

Espere la aprobación de Meta. Los nombres deben coincidir con las variables de `.env`.

## 7. Iniciar el servicio

Ejecute:

```powershell
.\scripts\run-server.ps1
```

Déjelo abierto. Compruebe desde el mismo computador:

```powershell
Invoke-RestMethod http://localhost:8080/health
```

Debe responder `status: ok`.

Para que inicie automáticamente con Windows, cree una tarea en el Programador de tareas que ejecute PowerShell con:

```text
-ExecutionPolicy Bypass -File "C:\RUTA\aplicacionPizeria\scripts\run-server.ps1"
```

Configure la tarea para iniciar al encender el computador y reiniciar si falla.

## 8. Compilar e instalar la aplicación Android

Ejecute:

```powershell
.\scripts\build-apk.ps1
```

El APK se genera en:

```text
androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

Copie ese archivo al teléfono, permita temporalmente instalar aplicaciones desde esa fuente e instálelo. Para distribución permanente se debe crear una firma de producción.

## 9. Conectar la aplicación

1. Abra **Kevin's Pizza Pedidos**.
2. Pulse **Configurar**.
3. Introduzca la URL del servicio:
   - En la misma red Wi-Fi: `http://IP-DEL-COMPUTADOR:8080`.
   - Desde cualquier lugar: la URL HTTPS pública usada para el webhook.
4. Introduzca exactamente `ADMIN_API_KEY`.
5. Pulse **Guardar** y luego **Actualizar**.

No utilice `localhost` en el teléfono: allí significa el propio teléfono.

## 10. Probar un pedido completo

1. Desde otro número escriba `HOLA` al WhatsApp del negocio.
2. Escriba el pedido naturalmente, por ejemplo: `Quiero dos pizzas personales y una gaseosa, por favor`.
3. Elija recoger o domicilio.
4. Si elige domicilio, envíe barrio, dirección y ubicación actual.
5. Elija efectivo o Nequi.
6. Si elige Nequi, envíe una captura como imagen.
7. En la app administrativa pulse **Actualizar**.
8. Abra el pedido y revise total, dirección, mapa y captura.
9. Apruebe o rechace el pago.
10. Cambie el pedido a confirmado y luego a preparación.
11. Para recogida pulse **Listo para recoger**.
12. Para domicilio pulse **Salió a domicilio** y finalmente **Marcar entregado**.
13. Compruebe que el cliente recibió los mensajes correspondientes.

## 11. Copias de seguridad y limpieza

- La app elimina de su caché local pedidos terminados de más de 30 días.
- El servicio elimina pedidos marcados como `DELIVERED` y sus capturas después de 30 días.
- Antes del cierre mensual, copie toda la carpeta `data` a una memoria o ubicación segura.
- Los pedidos pendientes, en preparación o sin entregar no se eliminan.

## 12. Diagnóstico rápido

- El bot no responde: revise que el servicio esté abierto, el webhook sea HTTPS y el token de Meta no haya vencido.
- La app no conecta: compruebe URL, clave, Wi-Fi y firewall del puerto 8080.
- No aparece la captura: el cliente debe enviarla como imagen, no como documento.
- No llega una notificación: verifique que la plantilla esté aprobada en idioma `es_CO` y que su nombre coincida con `.env`.
- El mapa no abre: el pedido debe tener una ubicación compartida, no únicamente una dirección escrita.

## 13. Instalar el servidor en otro computador Windows

Genere el paquete portátil ejecutando:

```powershell
.\scripts\build-windows-server-package.ps1
```

El archivo resultante es `dist/KevinPizza-Servidor-Windows.zip`. Java y ngrok ya
están incluidos; el computador nuevo no necesita Android Studio ni Gradle.

1. Apague el servidor y ngrok en el computador anterior.
2. Copie el ZIP al computador nuevo y extráigalo.
3. Copie de forma privada el archivo `.env` a la carpeta extraída. No lo envíe por chat.
4. Si desea conservar los pedidos, copie también la carpeta `data`.
5. Ejecute dentro de la carpeta extraída:

```powershell
powershell -ExecutionPolicy Bypass -File .\install.ps1
```

6. Pegue el authtoken de la misma cuenta de ngrok cuando se solicite.
7. El instalador inicia el servicio y configura el inicio automático de Windows.

El dominio y la configuración de la app Android no cambian. Solo un computador
debe ejecutar el dominio gratuito de ngrok al mismo tiempo.
