# PlantCensus - Contexto canónico del sistema para IA

```yaml
document_type: system_context
project: PlantCensus
developed_by: IronMesh
document_version: 2.0
status: experimental_prototype
primary_language: Spanish
target_scope: global_agriculture
interface: local_web
active_model: maize_center_heatmap_v10
last_updated: 2026-12-09
```

## 1. Propósito

PlantCensus es un prototipo experimental para detectar centros de plántulas de maíz en video y acumular un conteo al cruzar una línea horizontal. La interfaz actual es una página local: se adjunta un video, se reproduce de corrido y se muestra un total de plantas contadas.

No es una herramienta agronómica validada. El total experimental debe contrastarse con conteo manual en campo.

## 2. Estado real

### Implementado

- Visor web en `web/`.
- Carga local del video, sin subirlo a un servidor.
- Inferencia en el navegador con ONNX Runtime Web.
- Modelo activo `web/public/models/maize_center_heatmap_v10.onnx`.
- El mismo criterio de sectores solapados, umbral y fusión de picos que usaba el prototipo Android.
- Reproducción fluida con búfer sincronizado (~200–350 ms de retardo) e interpolación entre dos análisis reales (`web/src/sync.js`), pintando fotograma y puntos en el mismo paso de canvas. Al pausar se posiciona en el fotograma exacto que estaba en pantalla.
- Línea de conteo horizontal ajustable sobre los seguimientos confirmados de `web/src/sync.js`: suma 1 al cruzar de arriba hacia abajo y cambia el borde de amarillo a verde.
- Scripts de preparación, entrenamiento y exportación en `src/`.

### Experimental o limitado

- El modelo fue entrenado con centros de plántulas de maíz. No generaliza solo por cambiar de cultivo.
- En la evaluación histórica del pipeline por sectores, sobre 20 imágenes retenidas, la precisión fue 0,5878, el recall 0,5918 y el F1 0,5898. Esas cifras no son validación de campo.
- Omite plantas chicas, oscuras o poco contrastadas y puede marcar rastrojo o pasto.
- El total por línea depende de que el modelo marque la planta arriba de la línea. El seguimiento tolera un análisis perdido y un salto largo hacia abajo; un centro que aparece por primera vez ya debajo de la línea no se cuenta.
- Los datasets, las etiquetas y los checkpoints de PyTorch no están en Git.

### Planeado, no implementado

- Aplicación React Native para Android e iOS reutilizando este ONNX y estas reglas de picos.
- Conteo refinado con corredor lateral, historial y validación de campo (la web ya suma por cruce de línea).
- Corrección manual de centros y reentrenamiento desde la web.
- GPS, lotes, historial y exportación de recorridos.
- Modelos validados para maíz u otros cultivos.

El prototipo Android en Java fue retirado del repositorio el 9 de diciembre de 2026. Su historial queda en `docs/CURRENT_STATUS_*.md` y `docs/PLAY_STORE_RELEASE.md`.

## 3. Repositorio

```text
./
├── web/                     # visor de video
│   └── public/models/       # maize_center_heatmap_v10.onnx
├── src/                     # preparación, entrenamiento y exportación
├── docs/                    # contexto e historial
├── dataset/                 # no versionado
└── models/                  # checkpoints no versionados
```

## 4. Modelo visual

Entrada: RGB `384 x 384`, `float32`, forma `[1, 3, 384, 384]`, valores de 0 a 1, orden canal-alto-ancho. El nombre de entrada exportado es `image`.

Salida: logits de un heatmap, forma `[1, 1, 384, 384]`. No es una caja ni una clase de cultivo.

Parámetros de la web, tomados del pipeline móvil:

- El cuadro se reduce para que su lado mayor no supere 960 px.
- El cuadro completo entra en una sola pasada de 384 px. Lo que sobra del lado corto queda en negro.
- Un pico se conserva en pausa si su probabilidad es al menos 0,20 y es máximo local. Durante la reproducción el worker extrae desde 0,10 para que `web/src/sync.js` mantenga vivas las plantas ya confirmadas sin parpadeo (doble umbral estilo ByteTrack).
- Dentro de un sector, picos a 9 px o menos se fusionan.
- Entre sectores, picos a menos del 2,5 % del lado menor se fusionan.
- Cada centro conservado se dibuja con un borde amarillo redondeado sobre el video y cambia a verde al cruzar la línea de conteo.

Arquitectura de entrenamiento: `lraspp_mobilenet_v3_large` de torchvision, una clase, gaussiana fija en el centro de cada planta. El script es `src/train_maize_center_heatmap.py`. La etiqueta histórica es `maize_center` o el centro de una caja `maize_seedling`. `uncertain_cluster` no es una planta.

## 5. Cómo debe actuar otra IA

1. Leer este documento y `docs/CODE_GUIDE.md`.
2. Inspeccionar el código real.
3. No dar por existente la app Android, el tracker ni el recorrido con GPS.
4. No presentar el prototipo como herramienta agronómica validada.
5. Mantener el contrato del ONNX si se cambia la web o, más adelante, la app móvil.
6. Actualizar este documento y `docs/CODE_GUIDE.md` si cambia la arquitectura, el flujo de análisis o el modelo.
