KEVINPIZZA - INSTALACION DEL SERVIDOR EN WINDOWS

1. Extraiga todo el ZIP en una carpeta.
2. Copie de forma segura el archivo .env del computador anterior a la carpeta extraida.
   No lo envie por chat ni correo: contiene claves privadas.
3. Opcional: para conservar pedidos y comprobantes, copie la carpeta data del
   computador anterior dentro de la carpeta extraida. Solo se importa si el
   computador nuevo todavia no tiene una base de datos.
4. En PowerShell, dentro de la carpeta extraida, ejecute:

   powershell -ExecutionPolicy Bypass -File .\install.ps1

5. Cuando se solicite, pegue el authtoken de la misma cuenta de ngrok.
6. El instalador copia el servidor a:

   %LOCALAPPDATA%\KevinPizzaServer

7. El servidor y ngrok se iniciaran automaticamente al iniciar sesion en Windows.

COMANDOS UTILES

Iniciar:
  powershell -ExecutionPolicy Bypass -File "$env:LOCALAPPDATA\KevinPizzaServer\start-all.ps1"

Ver estado:
  powershell -ExecutionPolicy Bypass -File "$env:LOCALAPPDATA\KevinPizzaServer\status.ps1"

Detener:
  powershell -ExecutionPolicy Bypass -File "$env:LOCALAPPDATA\KevinPizzaServer\stop-all.ps1"

IMPORTANTE

- Solo un computador puede usar al mismo tiempo el dominio gratuito de ngrok.
- Antes de activar el computador nuevo, detenga el servidor y ngrok del anterior.
- La carpeta data contiene pedidos y comprobantes. Copiela al nuevo servidor si desea conservarlos.
- Mantenga Windows encendido, conectado a Internet y con la sesion iniciada.
- La app Android sigue usando:
  https://refinery-splurge-catchable.ngrok-free.dev
