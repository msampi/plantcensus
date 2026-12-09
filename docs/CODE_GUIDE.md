# PlantCensus - Guía humana del código

Interfaz actual: **visor web local**. Modelo activo: **heatmap de centros de maíz V10**.

## Qué hace hoy

1. Adjuntar un video desde el disco.
2. Cargar `maize_center_heatmap_v10.onnx` en el navegador.
3. Analizar el cuadro visible y dibujar un centro por cada pico aceptado.
4. Reproducir el video de corrido, a velocidad normal o lenta. El modelo mira cada cuadro completo una sola vez. Un punto no se mueve si el centro nuevo está cerca; solo avanza cuando la planta se desplazó de verdad.
5. El conteo por línea existe en `web/src/counting.js`, pero está oculto en la página (`COUNTING_ENABLED` en `main.js`). En pantalla solo se ven los centros del último análisis.

El total depende del modelo y de un seguimiento simple entre análisis; conviene contrastarlo con un conteo manual.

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

Preparan la página y el overlay de puntos. Durante la reproducción el video sigue a velocidad normal. Si el centro nuevo cae cerca del punto, el punto se queda. Si la planta se movió, el punto va a ese centro. Al pausar, se muestra el centro exacto de ese cuadro.

### `web/src/motion.js`

Compara cada centro con el punto anterior. Ignora el temblor corto y conserva el movimiento cuando el desplazamiento es mayor.

### `web/src/counting.js`

Asocia centros entre análisis y suma uno al total cuando un seguimiento que estuvo arriba de la línea pasa debajo. Tolera un análisis sin detección y un salto largo hacia abajo, que es el movimiento al caminar hacia el surco.

### `web/src/worker.js`

Carga ONNX Runtime Web y el modelo. Analiza el cuadro completo en una sola pasada y devuelve los centros. Con la página aislada usa hasta cuatro hilos de WASM.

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
- El conteo asocia centros solo entre análisis cercanos. No hay GPS, historial ni cuentas.
- La evaluación documentada del pipeline, F1 0,5898 en 20 imágenes retenidas, es experimental.

## Dirección siguiente

La app React Native para Android e iOS debería cargar este mismo ONNX y aplicar estas mismas reglas de picos. Conviene agregarla cuando el conteo por cuadro ya resulte útil al revisar videos. El conteo de plantas únicas es un problema aparte y todavía no está resuelto en la web.
