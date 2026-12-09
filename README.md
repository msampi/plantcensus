# PlantCensus

Prototipo experimental para detectar centros de plántulas de maíz en un video.

> Los resultados del modelo no están validados para decisiones agronómicas.

## Probar un video

```bash
cd web
npm install
npm run dev
```

Abrí la dirección que muestra Vite, adjuntá un video, ajustá la **línea de conteo** y pulsá **Reproducir y contar**. El video corre fluido con un breve búfer sincronizado; cada planta confirmada se enmarca en amarillo y pasa a verde al cruzar la línea y sumar al total.

El modelo usado es `web/public/models/maize_center_heatmap_v10.onnx`.

## Qué hay en el repositorio

```text
web/    Visor local del video
src/    Preparación, entrenamiento y exportación del modelo
docs/   Contexto del sistema e historial del prototipo Android
```

Los datasets, videos, etiquetas y checkpoints de PyTorch no están versionados.

## Entrenar de nuevo

Los scripts de `src/` siguen disponibles. El entrenamiento del heatmap de centros está en `src/train_maize_center_heatmap.py` y la exportación ONNX en `src/export_maize_center_v10_onnx.py`. Hace falta el dataset local, que no está en Git.

## Estado

La interfaz actual es la web. La aplicación Android se retiró. Una app React Native para Android e iOS queda para cuando este conteo por cuadro esté revisado.
