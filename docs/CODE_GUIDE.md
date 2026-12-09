# PlantCensus - Guía humana del código

Interfaz actual: **visor web local**. Modelo activo: **heatmap de centros de maíz V10**.

## Qué hace hoy

1. Adjuntar un video desde el disco.
2. Cargar `maize_center_heatmap_v10.onnx` en el navegador.
3. Analizar el cuadro visible y dibujar un centro por cada pico aceptado.
4. Reproducir el video de corrido. El modelo analiza un cuadro por vez sin frenar la imagen; las cruces se actualizan al terminar cada análisis.
5. Mostrar cuántos centros hay en ese cuadro.

Ese conteo no identifica plantas a lo largo del video. Si la misma planta aparece en el cuadro siguiente, vuelve a contarse.

## Cómo probarlo

Desde la raíz del repositorio:

```bash
cd web
npm install
npm run dev
```

`npm test` comprueba el armado de sectores, los picos y la fusión, sin ejecutar el modelo.

## Dónde está cada cosa

### `web/index.html`, `web/src/main.js` y `web/src/styles.css`

Preparan la página, leen el video, envían cada cuadro al worker y dibujan cruces en cada centro. Durante la reproducción el video sigue a velocidad normal. Al pausar o mover la posición, se analiza el cuadro visible.

### `web/src/worker.js`

Carga ONNX Runtime Web y el modelo. Recorre los sectores de un cuadro, uno detrás de otro, y devuelve los centros fusionados.

### `web/src/geometry.js`

Calcula el tamaño de trabajo, los sectores, el tensor RGB y los máximos locales. Está separado del runtime para poder probarlo sin navegador.

### `web/public/models/maize_center_heatmap_v10.onnx`

Es el único modelo que usa la web. Los archivos de ONNX Runtime que necesita el navegador se copian a `web/public/ort/` al ejecutar `npm run dev` y no se versionan.

### `src/`

Scripts de preparación de datos, entrenamiento y exportación. Siguen siendo la vía para reentrenar cuando haya imágenes y etiquetas locales. `dataset/` y `models/` están fuera de Git.

Antes de reemplazar el ONNX de la web:

1. Confirmar que la entrada sigue siendo RGB `384 x 384` en rango 0–1.
2. Confirmar que la salida sigue siendo un heatmap de logits.
3. Probar un video conocido y revisar los centros a ojo.
4. No cambiar el archivo solo porque mejora unas pocas imágenes.

## Límites conocidos

- El modelo es de plántulas de maíz.
- Plantas chicas, oscuras o mezcladas con pasto se pierden con frecuencia.
- Puede marcar falsos centros en rastrojo y vegetación parecida.
- No hay seguimiento temporal, GPS, historial ni cuentas.
- La evaluación documentada del pipeline, F1 0,5898 en 20 imágenes retenidas, es experimental.

## Dirección siguiente

La app React Native para Android e iOS debería cargar este mismo ONNX y aplicar estas mismas reglas de picos. Conviene agregarla cuando el conteo por cuadro ya resulte útil al revisar videos. El conteo de plantas únicas es un problema aparte y todavía no está resuelto en la web.
