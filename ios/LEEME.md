# VeloMini para iPhone

App compañera del ciclocomputador (como la de Magene o Wahoo). Versión 0.1: le manda al ciclo
el GPS del iPhone por Bluetooth (servicio "VeloMini Link"; formato en `VeloMiniCompanion/LinkProtocol.swift`
y en `app/src/main/java/mx/velomini/link/PhoneLink.kt`, deben coincidir).

## Instalarla en el iPhone (una vez)

1. **Instala Xcode** desde la Mac App Store o desde https://developer.apple.com/download/applications/
   (gratis con tu Apple ID). Si no cabe en el disco de tu Mac, puedes descomprimir el `.xip` en una
   memoria USB y abrir `Xcode.app` desde ahí. La primera vez te pedirá tu contraseña para instalar componentes.
2. Abre `ios/VeloMiniCompanion.xcodeproj`. En Xcode › Settings › Accounts agrega tu Apple ID.
3. Target **VeloMini › Signing & Capabilities**: Team = "(tu nombre) (Personal Team)". Si dice que
   el Bundle Identifier ya existe, cámbialo, por ejemplo `mx.velomini.companion.tunombre`.
4. Conecta el iPhone por cable y toca **Confiar**. En el iPhone: Ajustes › Privacidad y seguridad ›
   **Modo de desarrollador** › activar (se reinicia).
5. En Xcode elige tu iPhone arriba y presiona ▶. La primera vez, en el iPhone: Ajustes › General ›
   VPN y gestión de dispositivos › tu Apple ID › Confiar.

Con Apple ID gratis la app funciona **7 días**; luego se vuelve a instalar igual (▶, 1 minuto).
Con la cuenta de desarrollador (99 USD/año) dura 1 año y se puede instalar por TestFlight.

## Usarla

- En el ciclo: Ajustes › "Usar el GPS de mi iPhone" (viene activado).
- Abre VeloMini en el iPhone, permite Bluetooth y ubicación ("Siempre" es lo mejor).
- Si dice "Conectado, sin enlace": iPhone › Ajustes › Bluetooth › ⓘ del ciclo › Omitir, y vincular de nuevo.
- En el ciclo, Inicio › diagnóstico de GPS muestra "GPS del iPhone: en uso".

## Probar sin iPhone

`MacPrueba/correr.sh 60` hace de iPhone desde la Mac (solo Command Line Tools) y le manda al ciclo
un recorrido falso por San Felipe durante 60 s. `--solo-formato` revisa que el formato coincida.
