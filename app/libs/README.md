# Librería ANT+ de Garmin

`antpluginlib_3-9-0.aar` es la **ANT+ Android Plugin Library 3.9.0**, publicada por
Garmin Canada (Dynastream) en <https://github.com/ant-wireless/ANT-Android-SDKs>.

**Este archivo no es parte del código de VeloMini y no está bajo la Licencia Apache 2.0.**
Se incluye sin ninguna modificación, en forma binaria, bajo la *ANT+ Shared Source License*,
que permite redistribuirlo siempre que se reproduzca su aviso de copyright (abajo y en
`THIRD_PARTY_NOTICES.txt`; la app también lo muestra en *Ajustes › Licencias de terceros*).

## Reglas para quien contribuya

Para respetar la licencia de Garmin y evitar problemas legales:

1. **No modifiques, descompiles ni hagas ingeniería inversa** de este `.aar`.
   La licencia lo prohíbe expresamente.
2. **Nunca subas al repositorio la "ANT+ Network Key"**, ni en código ni en configuración.
   Solo la reciben los ANT+ Adopters y no se puede redistribuir. VeloMini no la necesita:
   la librería se comunica con los servicios ANT+ ya instalados en el teléfono.
3. **No elimines este aviso ni el de `THIRD_PARTY_NOTICES.txt`** al redistribuir el código o un APK.
4. **No uses el logotipo de ANT+ ni digas que VeloMini está "ANT+ Certified".** Eso requiere
   membresía y certificación de ANT Wireless. Sí se puede decir que es compatible con
   sensores ANT+.
5. Para actualizar la librería, baja la nueva versión **solo del repositorio oficial** de arriba
   y actualiza este archivo y `THIRD_PARTY_NOTICES.txt`.

## Licencia

```
This software is subject to the ANT+ Shared Source License www.thisisant.com/swlicenses
Copyright (c) Garmin Canada, Inc. 2019
All rights reserved.
```

El texto completo de la licencia está en [`THIRD_PARTY_NOTICES.txt`](../../THIRD_PARTY_NOTICES.txt).
