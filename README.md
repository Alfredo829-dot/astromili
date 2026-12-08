# AstroMili 🌌

Cámara para Android (Camera2) de **larga exposición** y **astrofotografía**, más un modo **Foto normal** mejorado.

## Modos
- **🌌 Cielo / Estrellas** — 2, 6 u 8 min. Toma muchas fotos con la exposición más larga que deje tu sensor, quita pixeles calientes, (opcional) resta cuadros oscuros, **alinea las estrellas** (rotación + traslación) y apila con **promedio con recorte sigma** (borra aviones/satélites). **Foto real, sin IA.**
- **✨ Estelas de luz** — apilado **máximo/aclarar** para estelas de estrellas o luces de carros. **Foto real, sin IA.**
- **📷 Foto normal** — 5 pasos que puedes prender/apagar: 1) Limpia (fusión de ráfaga + quitar ruido), 2) Recupera luz (tonos locales), 3) **Agranda con IA** (ESRGAN 4x TFLite en el cel, sin internet, por mosaicos; la foto se marca *Mejorada con IA*), 4) Afila solo donde hay bordes (sin halos), 5) Colorea (vibrancia + contraste) y exporta JPEG/PNG. Comparador antes/después.

Controles manuales: ISO, obturador por toma, enfoque (botón ∞ Infinito), balance de blancos. Si la cámara es LIMITED/LEGACY sin control manual, cae a modo automático y lo avisa. Retraso de 3/5/10 s, pantalla siempre prendida, visión nocturna roja. Guarda en `Pictures/AstroCam`.

## Compilar
```
./fetch-deps.sh   # TFLite + modelo
./test.sh         # pruebas de la matemática (sin Android)
./build.sh        # APK firmado (aapt2 + javac + d8, sin Gradle)
```
Licencias: TensorFlow Lite y modelo ESRGAN — Apache 2.0.
