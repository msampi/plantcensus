# PlantCensus - Guía humana del código

Interfaz actual: **visor web local**. Modelo activo: **heatmap de centros de maíz V10**.

## Qué hace hoy

1. Adjuntar un video desde el disco.
2. Cargar `maize_center_heatmap_v10.onnx` en el navegador.
3. Analizar el cuadro visible y dibujar un centro por cada pico aceptado.
4. Reproducir el video fluido con un búfer sincronizado (~200–350 ms de retardo). Cada fotograma se dibuja en pantalla junto con los puntos interpolados entre dos análisis reales del modelo (el anterior y el siguiente), sin adivinar hacia el futuro.
5. Acumular **plantas contadas** usando los mismos seguimientos confirmados de `web/src/sync.js`: cuando un borde amarillo cruza la línea horizontal de arriba hacia abajo, suma 1 y cambia a borde verde. Se puede ajustar la altura de la línea y reiniciar el contador en cualquier momento.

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

Preparan la página y el canvas de dibujo sincronizado. Durante la reproducción, los fotogramas decodificados entran en un búfer corto (`ImageBitmap`) y se pintan en pantalla con ~200–350 ms de retardo junto con los puntos interpolados para ese instante exacto. Al pausar, el video vuelve al instante exacto que se veía en pantalla y se analiza ese cuadro.

### `web/src/sync.js`

Mantiene seguimientos persistentes con doble umbral (`0,20` para confirmar plantas nuevas y `0,10` para mantenerlas vivas), rellena huecos de 1 a 5 análisis perdidos, filtra destellos de un solo cuadro y aplica suavizado lineal centrado en el tiempo (`±0,13 s`) para amortiguar temblores chicos sin introducir retraso.

### `web/src/counting.js`

Asocia centros entre análisis y suma uno al total cuando un seguimiento que estuvo arriba de la línea pasa debajo. Tolera un análisis sin detección y un salto largo hacia abajo, que es el movimiento al caminar hacia el surco.

### `web/src/worker.js`

Carga ONNX Runtime Web y el modelo. Recibe el cuadro ya escalado en `384 × 384` (con bandas negras en el lado corto), arma el tensor RGB directo y devuelve los centros. Con la página aislada usa hasta cuatro hilos de WASM.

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
