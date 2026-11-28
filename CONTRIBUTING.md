# Cómo contribuir a VeloMini

¡Gracias por querer ayudar! VeloMini crece con lo que cada quien aporta: código, pruebas en
la bici, traducciones, ideas o simplemente contar en qué teléfono lo usas.

## Formas de ayudar (de menos a más código)

- 🚴 **Pruébalo y cuéntanos.** Abre un *issue* con tu modelo de teléfono, tus sensores y cómo
  te fue. Con eso armamos la lista de equipos recomendados.
- 🐞 **Reporta errores.** Si la app se cerró, al volver a abrirla te ofrece el reporte del error:
  pégalo en el *issue*.
- 📸 **Capturas y videos** de VeloMini en ruta para el README.
- 🌍 **Traduce.** Hoy la app solo está en español (`app/src/main/res/values/strings.xml` y textos
  dentro del código). Inglés y portugués serían un gran salto.
- 🛠️ **Programa.** Revisa los *issues* con la etiqueta `buena primera contribución`.
- 🤖 **Explora la IA.** El coach está hecho de reglas intercambiables (`ride/Coach.kt`):
  es el lugar ideal para experimentar con un coach inteligente.

## Preparar el proyecto

1. Instala Android Studio (trae JDK 17 y el Android SDK).
2. Haz un *fork*, clónalo y ábrelo en Android Studio.
3. Opcional: copia `local.properties.example` a `local.properties` para Strava.
4. Comprueba que todo está bien:

   ```bash
   ./gradlew testLigeroDebugUnitTest assembleLigeroDebug
   ```

Sin bici a la mano, activa **Ajustes › Pruebas › Modo demo**: simula sensores y GPS.

## Enviar un cambio

1. Crea una rama con un nombre claro: `traduccion-ingles`, `sensor-radar`, `arregla-autopausa`.
2. Haz cambios pequeños y enfocados. Uno por *pull request* es más fácil de revisar.
3. Si cambias cálculos (distancia, potencia, zonas, "pegar al camino") agrega o ajusta una
   prueba en `app/src/test/`.
4. Si cambias el formato de **VeloMini Link**, actualiza los dos lados (`PhoneLink.kt` y
   `LinkProtocol.swift`) y el paquete de ejemplo de ambas pruebas.
5. Abre el *pull request* explicando qué cambia y cómo lo probaste (teléfono, sensores, en
   ruta o en modo demo).

## Estilo

- Kotlin con el estilo oficial (`kotlin.code.style=official`).
- Comentarios y textos de la app en español claro, pensando en ciclistas, no en ingenieros.
- Recuerda que el teléfono de referencia tiene **1 GB de RAM**: evita librerías pesadas, hilos
  de más y trabajo innecesario cada segundo.

## Reglas legales (importantes)

Para que VeloMini pueda seguir siendo libre y sin problemas legales:

- **Nunca subas credenciales**: ni de Strava, ni llaves de API, ni tu `local.properties`.
- **Librería ANT+:** no la modifiques ni la descompiles, y nunca agregues la *ANT+ Network Key*.
  Lee [app/libs/README.md](app/libs/README.md).
- **Solo código que puedas compartir.** No copies código de apps o firmware comerciales
  (Garmin, Wahoo, etc.) ni de proyectos con licencias incompatibles con Apache 2.0.
  Si agregas una dependencia, anótala con su licencia en `NOTICE` y `THIRD_PARTY_NOTICES.txt`.
- **Sin logotipos de terceros** (Strava, ANT+, Garmin...) en la app o el repositorio.
- Al enviar un *pull request* aceptas que tu aportación se publique bajo la
  [Licencia Apache 2.0](LICENSE), como dice su sección 5.

## Convivencia

Este es un espacio amable. Lee el [Código de conducta](CODE_OF_CONDUCT.md).
