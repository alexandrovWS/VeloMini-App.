<p align="center">
  <img src="docs/assets/banner.svg" alt="VeloMini: el ciclocomputador libre para cualquier teléfono Android" width="100%">
</p>

<p align="center">
  <a href="https://github.com/alexandrovWS/VeloMini-App./actions/workflows/android.yml"><img alt="Compilación" src="https://github.com/alexandrovWS/VeloMini-App./actions/workflows/android.yml/badge.svg"></a>
  <a href="LICENSE"><img alt="Licencia Apache 2.0" src="https://img.shields.io/badge/licencia-Apache%202.0-FF6D00?style=flat-square"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-1.9-7F52FF?style=flat-square&logo=kotlin&logoColor=white">
  <img alt="iPhone SwiftUI" src="https://img.shields.io/badge/iPhone-SwiftUI-F05138?style=flat-square&logo=swift&logoColor=white">
  <a href="CONTRIBUTING.md"><img alt="Contribuciones bienvenidas" src="https://img.shields.io/badge/PRs-bienvenidos-FF6D00?style=flat-square"></a>
  <img alt="Hecho en México" src="https://img.shields.io/badge/hecho%20en-M%C3%A9xico-006847?style=flat-square">
</p>

<p align="center">
  <a href="#qué-hace">Qué hace</a> ·
  <a href="#el-teléfono-cuál-usar">Qué teléfono usar</a> ·
  <a href="#compilar">Compilar</a> ·
  <a href="#hacia-dónde-va">Hacia dónde va</a> ·
  <a href="CONTRIBUTING.md">Contribuir</a>
</p>

# VeloMini

**Un ciclocomputador libre que corre en un teléfono Android barato.**

VeloMini convierte un teléfono pequeño (o uno viejo que ya no usas) en un ciclocomputador
completo, al estilo de los de Garmin, Wahoo o Hammerhead: graba tus salidas, se conecta a
tus sensores, te muestra mapas sin señal, te guía en tus entrenamientos y sube todo a Strava.
Todo el código es abierto, y la idea es que la comunidad lo lleve mucho más lejos.

> **Estado:** prototipo funcional. El proyecto compila, sus pruebas automáticas pasan y se
> genera el APK listo para instalar. Se desarrolló sobre un teléfono de 1 GB de RAM con Android 10,
> así que está pensado para equipos modestos.

---

## ¿Por qué VeloMini?

Un ciclocomputador comercial cuesta varios miles de pesos. Casi todo lo que hace
(GPS, Bluetooth, pantalla, batería) ya lo trae cualquier teléfono. VeloMini aprovecha eso:

- **Barato:** un teléfono mini de gama baja, o uno reciclado, sirve.
- **Sin cuentas ni nube propia:** tus actividades se guardan en el teléfono como GPX/TCX.
- **Funciona sin señal:** mapas sin conexión y sensores por Bluetooth, sin internet.
- **Abierto:** puedes cambiar cualquier pantalla, alerta o cálculo, y compartir la mejora.

## Qué hace

### Grabación y datos
- Graba cada segundo: posición, velocidad, distancia, altitud, ascenso, pendiente,
  frecuencia cardiaca, cadencia y potencia.
- **39 campos de datos** para armar tus pantallas: velocidad media y máxima, potencia 3 s,
  potencia normalizada, factor de intensidad, W/kg, trabajo (kJ), calorías, zonas de FC y de
  potencia, datos por vuelta, distancia a destino, batería, canción que suena y más.
- Pantallas configurables: mantén presionado un campo para cambiarlo, agrega o quita pantallas.
- Auto-pausa (nunca por perder la señal GPS), vueltas, atenuación automática de pantalla para
  ahorrar batería y botones de volumen para cambiar de pantalla con guantes o lluvia.
- **Perfiles de actividad:** Ruta, Montaña, Gravel, Rodillo, Urbana y E-bike. Cada uno decide si
  usa GPS y con qué deporte se sube a Strava.

### Sensores
- **Bluetooth LE** estándar: pulsómetros, sensores de velocidad/cadencia, potenciómetros y
  rodillos inteligentes (FTMS). En rodillo calcula la velocidad virtual con la potencia.
- **ANT+** con la librería oficial de Garmin. Como casi ningún teléfono trae radio ANT, funciona
  con una memoria ANT+ USB y un adaptador OTG.

### GPS y mapas
- Ubicación fusionada de Google (GPS + Wi-Fi) cuando el teléfono tiene Play Services; si no,
  el chip GPS directo. El acelerómetro evita las "velocidades fantasma" estando quieto.
- **"Pegar al camino":** filtra el GPS (Kalman) y coloca tu posición sobre la calle correcta del
  mapa, como Garmin o Strava. Los giros y el trazo en Strava salen limpios.
- Mapas de **OpenStreetMap**, en línea y **sin conexión** (mapas vectoriales Mapsforge).
  Con Wi-Fi puede bajar sola el mapa de tu zona.
- **Rutas GPX** para seguir, con aviso si te sales del camino.

### Entrenamiento y coach
- **Entrenamientos estructurados escritos como texto**, por zonas o por rangos exactos:
  `10m Z1, 4x(4m Z5, 3m Z2), 10m Z1`. El coach te avisa si te pasas o te quedas abajo.
- Zonas de FC por % de FC máxima o con tus propios límites (compatible con el esquema de
  TrainingPeaks Z5a/Z5b/Z5c), y zonas de potencia por FTP.
- **Alertas** con sonido y vibración, cada una con su sonido para reconocerla sin mirar:
  hidratación, comida, zona máxima, entrenamiento y fuera de ruta.
- Importar entrenamientos y zonas con un enlace o un QR (`velomini://workout?...`),
  siempre con confirmación.

### Historial y Strava
- Lista de actividades con detalle tipo Garmin Connect: resumen, mapa, gráficas y tiempo en zonas.
- Subida a **Strava** con su API oficial (OAuth2), automática al terminar si quieres.
- Compartir o exportar el archivo GPX/TCX.

### Música y extras
- **Control remoto de la música** de tu teléfono principal por Bluetooth: VeloMini se anuncia
  como un control de manubrio (HID), funciona con Android y iPhone sin instalar nada.
- Con iPhone, además ve el título y artista de la canción (Apple Media Service).
- Timbre de bici sintetizado, tema oscuro o claro para pleno sol, colores de acento.
- **Modo launcher:** el teléfono puede encender directo en VeloMini, como un aparato dedicado.
- **Modo demo:** simula sensores y GPS para probar todo sin bici.
- Si la app se cierra por un error, guarda el reporte para poder enviarlo.

### Dos versiones del APK

| Versión | Para quién |
|---|---|
| `completo` | Muestra el título de la canción en reproductores Android (usa el acceso a notificaciones). |
| `ligero` | Sin acceso a notificaciones, para que Google Play Protect deje instalarlo desde WhatsApp o Drive. La música se controla igual, solo no se ve el título. |

## App compañera para iPhone

En `ios/` está **VeloMini Companion**, una app en SwiftUI que le pasa al ciclocomputador el GPS
del iPhone por Bluetooth. El GPS de un iPhone (doble frecuencia) es mucho más preciso que el de
un teléfono barato, y mientras está conectado el GPS del ciclo se apaga y ahorra batería.

Usa un protocolo propio, **VeloMini Link**: un paquete de 20 bytes que cabe en un solo mensaje
Bluetooth. El formato está documentado en `app/src/main/java/mx/velomini/link/PhoneLink.kt` y en
`ios/VeloMiniCompanion/LinkProtocol.swift`, y ambos lados se prueban con el mismo paquete de
ejemplo para que nunca se desincronicen. `ios/MacPrueba/` simula un iPhone desde la Mac para
probar sin iPhone. Instrucciones en [`ios/LEEME.md`](ios/LEEME.md).

## El teléfono: ¿cuál usar?

El prototipo se hizo con un **teléfono mini de gama baja** (tipo "I15 mini": procesador MediaTek
MT6580, 1 GB de RAM, 16 GB, Android 10). Todo el código está afinado para que corra fluido en
algo así: pocos hilos, caché de mapas limitada y gráficas ligeras.

**Puedes comprar uno específico para la bici, pero no es obligatorio.** Hay muchas posibilidades:

- **Un teléfono viejo** que ya no uses: segunda vida en lugar de basura electrónica.
- **Un mini teléfono** barato, que cabe en el manubrio como un ciclocomputador de verdad.
- **Un teléfono rugoso** (resistente al agua y golpes) para montaña o gravel.
- **Un teléfono con radio ANT+** integrado (algunos modelos antiguos de Samsung y Sony),
  para usar sensores ANT+ sin memoria USB.

Lo que conviene revisar:

| Requisito | Por qué |
|---|---|
| Android 8.0 o superior | Mínimo que pide la app. |
| Android 9 o superior | Para usarlo como control remoto de la música. |
| Bluetooth LE con modo "periférico" | Para el control de música y el enlace con iPhone. |
| GPS | Salvo que uses el GPS del iPhone o solo rodillo. |
| Buena pantalla al sol y batería | Lo que más se nota en ruta. |

Si pruebas VeloMini en otro teléfono, **cuéntanos cómo te fue** (abre un *issue* con el modelo):
así armamos entre todos una lista de equipos recomendados.

## Hacia dónde va

VeloMini empezó como un ciclocomputador, pero el objetivo es más grande: **un laboratorio
abierto para experimentar con firmware deportivo e inteligencia artificial** sobre hardware
barato. Algunas ideas que están sobre la mesa (¡ayuda bienvenida!):

- **App compañera para Android:** igual que la de iPhone, para pasar el GPS del teléfono
  principal, controlarlo, mostrar notificaciones y más.
- **Coach con IA:** el motor de alertas ya está diseñado para eso. Cada regla del coach es una
  pieza intercambiable (`Coach.rules` en `ride/Coach.kt`); una regla con IA podría consultar un
  modelo cuando haya señal, o uno pequeño dentro del teléfono, y convertir sus sugerencias en avisos.
- **Firmware dedicado:** ROM mínima o modo kiosco para que el teléfono sea solo ciclocomputador:
  arranque rápido, más batería, nada que distraiga.
- **Otros deportes:** correr, nadar en aguas abiertas, remo, patinaje. El motor de métricas y
  los sensores estándar sirven para mucho más que la bici.
- **Más idiomas:** hoy solo está en español. Traducir la app es una gran primera contribución.
- **Más sensores y pantallas:** radar, luces, cambios electrónicos, mapas de calor, segmentos.

## Estructura del código

```
app/                      App Android (Kotlin)
  src/main/java/mx/velomini/
    ride/                 Motor de la actividad: grabación, GPS, coach, entrenamientos,
                          "pegar al camino", GPX/TCX, Strava, sonidos
    sensors/              Bluetooth LE (HR, CSC, potencia, FTMS) y ANT+
    music/                Control remoto Bluetooth HID y Apple Media Service
    link/                 VeloMini Link: GPS del iPhone por Bluetooth
    data/                 Preferencias, campos de datos, perfiles, mapas sin conexión
    ui/                   Pantallas
  src/test/               Pruebas unitarias
  src/ligero/             Cambios de la versión "ligero"
  libs/                   Librería ANT+ oficial de Garmin (licencia propia, ver abajo)
ios/                      App compañera para iPhone (SwiftUI) y prueba desde Mac
```

## Compilar

Necesitas **JDK 17** y el **Android SDK 34** (Android Studio ya trae los dos).

```bash
git clone <url-de-este-repo>
cd VeloMini
./gradlew testLigeroDebugUnitTest     # corre las pruebas
./gradlew assembleLigeroDebug         # genera el APK
```

El APK queda en `app/build/outputs/apk/ligero/debug/`. Para la versión completa usa
`assembleCompletoDebug`. También puedes abrir la carpeta en Android Studio y presionar ▶.

### Strava (opcional)

Cada quien crea gratis su propia "app" de Strava en <https://www.strava.com/settings/api>
(dominio de callback: `localhost`). Hay dos formas de usarla:

1. **Recomendada para compartir:** compila sin credenciales y escribe tu Client ID y Client
   Secret en el teléfono, en *Ajustes › Strava › avanzado*. Se guardan solo en ese teléfono.
2. **Para uso personal:** copia `local.properties.example` a `local.properties` y pon ahí tus
   credenciales. `local.properties` nunca se sube a git.

> ⚠️ Las credenciales de `local.properties` quedan **dentro del APK**. No compartas ni publiques
> un APK compilado con tu Client Secret: cualquiera podría extraerlo.

### Sensores ANT+

En el teléfono instala *ANT Radio Service* y *ANT+ Plugins Service* (gratis, de Garmin). Si el
teléfono no trae radio ANT, agrega también *ANT USB Service* y conecta una memoria ANT+ USB con
un adaptador OTG. La pantalla de Sensores de VeloMini te dice qué falta.

## Contribuir

¡Toda ayuda suma! Probar en tu teléfono, reportar errores, traducir, mejorar pantallas, agregar
sensores o explorar la parte de IA. Lee [CONTRIBUTING.md](CONTRIBUTING.md) para empezar.

## Licencia y avisos legales

- El código de VeloMini se publica bajo la **[Licencia Apache 2.0](LICENSE)**.
- Los componentes de terceros conservan **su propia licencia**. Ver [NOTICE](NOTICE) y
  [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt).
- **La librería ANT+ (`app/libs/antpluginlib_3-9-0.aar`) NO está bajo Apache 2.0.** Es software
  de Garmin Canada distribuido bajo la *ANT+ Shared Source License*, que se incluye sin cambios
  y prohíbe descompilarla. Detalles en [app/libs/README.md](app/libs/README.md).
- Datos de mapas © colaboradores de OpenStreetMap, bajo licencia ODbL.
- La subida de actividades usa la API de Strava conforme a sus condiciones. Cada usuario usa sus
  propias credenciales.

**Marcas.** Garmin, ANT+, Strava, Apple, iPhone, Wahoo, Hammerhead, Karoo, Magene, TrainingPeaks,
Android, Google y Bluetooth son marcas de sus respectivos dueños. VeloMini es un proyecto
independiente: **no está afiliado, patrocinado ni aprobado** por ninguna de esas empresas. Se
mencionan solo para describir compatibilidad. VeloMini no usa sus logotipos ni dice tener
certificaciones (por ejemplo, no es un producto "ANT+ Certified").

El nombre **ARCAY LABS** y su logotipo son marcas de ARCAY LABS y **no** están cubiertos por la
licencia Apache 2.0. Puedes hacer forks y versiones propias de VeloMini, pero no presentarlas como
hechas o respaldadas por ARCAY LABS ni usar su logo en ellas.

**Seguridad.** VeloMini es un prototipo experimental, no un dispositivo médico. No mires la
pantalla cuando necesites atención en el camino, y úsalo bajo tu propio riesgo (ver la sección
de garantía de la licencia).

---

<p align="center">
  <a href="https://github.com/alexandrovWS">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="docs/assets/arcay-labs-blanco.png">
      <img src="docs/assets/arcay-labs.png" alt="ARCAY LABS" width="200">
    </picture>
  </a><br>
  <b>Designed by <a href="https://github.com/alexandrovWS">ARCAY LABS</a></b><br>
  <sub>Abierto para que la comunidad lo lleve más lejos. 🇲🇽</sub>
</p>

### In English, briefly

VeloMini is an open-source bike computer for cheap Android phones: BLE and ANT+ sensors, fused
GPS with map matching, offline OpenStreetMap maps, GPX routes, structured workouts written as
text, audio coach alerts, Strava upload, Bluetooth music remote, and an iPhone companion app that
shares its GPS over BLE. It targets 1 GB RAM devices and aims to become an open lab for sports
firmware and AI coaching. The UI is Spanish-only for now; translations are very welcome.
Licensed under Apache 2.0 (third-party components keep their own licenses).
