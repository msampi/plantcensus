# PlantCensus 1.12.5 - Estado técnico y experimental

Fecha de corte: **25 de agosto de 2026**.

Este documento registra el estado real después de integrar el detector de maíz
V9 y estabilizar el seguimiento sobre recorridos en video. No sustituye la
tarjeta del modelo ni constituye validación agronómica.

## Resultado actual

PlantCensus ejecuta en Android, sin conexión, un detector experimental de centros
de plantas de maíz. La aplicación muestra plantas visibles, asigna IDs
temporales y acumula plantas únicas durante un recorrido.

La versión canónica es Android **1.12.5**, `versionCode 38`. El APK de prueba es
`releases/PlantCensus-v1.12.5-camera-motion.apk`.

## Modelo activo

- Familia: heatmap de centros de planta.
- Checkpoint: `models/maize_center_heatmap_v9_march_video_split/best.pt`.
- ONNX: `models/maize_center_heatmap_v9_march_video_split/maize_center_heatmap_v9.onnx`.
- Asset Android: `mobile/android/app/src/main/assets/maize_center_heatmap_v9.onnx`.
- Entrada: RGB `256 x 256`, `float32`, `[1, 3, 256, 256]`.
- Umbral móvil: `0.18`.
- Solapamiento de sectores: `35 %`.
- Radio de unión de picos: `2.5 %` del lado menor.
- Control de desenfoque: relativo a la mediana móvil de nitidez, razón `0.45`.

La evaluación independiente del pipeline por sectores obtuvo precisión 0.5800,
recall 0.5918 y F1 0.5859 sobre 20 imágenes retenidas. Estos resultados son
experimentales y el dominio histórico no representa cultivos globales.

El modelo anterior de macetas permanece como asset de respaldo, pero no es el
modelo activo del análisis de maíz.

## Pipeline móvil 1.12.5

1. La cámara entrega una captura limitada a 960 píxeles en su lado mayor.
2. La captura se divide en cuadrados con 35 % de solapamiento.
3. Todos los sectores de un ciclo provienen de la misma captura.
4. Los picos cercanos de sectores solapados se fusionan.
5. Cada pico se convierte en una caja pequeña centrada en el núcleo estimado.
6. El tracker estima el desplazamiento común de la escena entre ciclos.
7. Las cajas se asignan globalmente a tracks recientes.
8. Un ID se confirma después de dos observaciones y al menos 180 ms.
9. Solo se dibujan IDs observados en la escena reconstruida actual.
10. La historia confirmada permanece en el total de plantas únicas.

Procesar todos los sectores de una misma captura corrigió la mezcla temporal de
sectores, pero aumenta el costo de inferencia respecto de procesar un sector por
ciclo.

## Semántica de IDs

- `Visibles`: IDs confirmados observados en la escena actual.
- `Únicas`: cantidad acumulada de historias de ID en el recorrido.
- Un ID es identidad temporal de seguimiento, no identidad biológica permanente.
- Los tracks activos vencen después de 7 segundos.
- La asociación visual dormida está desactivada para maíz porque plantas muy
  parecidas reutilizaban IDs antiguos.
- La compensación de movimiento usa el desplazamiento coherente de varias
  detecciones recientes; no usa profundidad, GPS por planta ni flujo óptico.

## Evolución y decisiones descartadas

### 1.12.1

Se analizaba un sector rotativo por ciclo para mejorar fluidez. Detectaba muchas
plantas, pero el conteo acumulado crecía poco porque se reutilizaban IDs.

### 1.12.2

Se redujo la vida de los tracks y se desactivó la reidentificación dormida. El
conteo comenzó a crecer, pero las cajas recientes permanecían visibles como
IDs latentes.

### 1.12.3

Se separó memoria interna y vida visual. Reducir solamente el tiempo de dibujo
no resolvió el caso `P-011`: el ID saltaba a detecciones cercanas y renovaba su
presencia.

### 1.12.4

Se reconstruyó la escena desde una caché de sectores y se restringió el
desplazamiento de IDs. Desaparecieron las cajas fantasma, pero mezclar sectores
capturados en distintos momentos fragmentó identidades. En una prueba el total
llegó aproximadamente a 185, evidenciando sobreconteo.

### 1.12.5

Todos los sectores se procesan desde la misma captura y se estima movimiento
global por traslación. Esta es la base estable actual.

## Pruebas manuales registradas

### Video repetido en televisor

Las grabaciones de pantalla realizadas el 25 de agosto permitieron separar tres
problemas: calidad del detector, cajas latentes y asociación de IDs. Filmar un
televisor introduce refresco, perspectiva y movimiento ajenos al recorrido
real; sirve para comparar versiones, no para medir precisión de campo.

### `20161228_152329.mp4`

Prueba recomendada de seguimiento porque presenta una vista superior, avance
continuo, plantas separadas y suelo/rastrojo. En la grabación de prueba
`WhatsApp Video 2026-08-25 at 10.17.33 PM.mp4`, la versión 1.12.5 avanzó de forma
progresiva hasta 30 IDs únicos. IDs como `P-011` y `P-021` acompañaron a la
misma planta durante el desplazamiento y desaparecieron al salir de escena.

Este resultado valida cualitativamente el comportamiento del tracker en ese
video, pero todavía falta un conteo manual de referencia para medir error.

### Fondo con pasto

Una prueba con otro video mostró menor detección cuando plantas pequeñas
comparten color y textura con pasto. No debe usarse para comparar totales con
el video anterior porque las escenas son diferentes. Es un caso futuro de
generalización del detector.

## Limitaciones conocidas

- El modelo omite plantas pequeñas, lejanas, oscuras o poco contrastadas.
- Existen falsos positivos en rastrojo y vegetación compatible.
- La compensación actual modela traslación, no rotación, escala, perspectiva ni
  profundidad.
- El análisis completo por sectores puede reducir la frecuencia de respuesta.
- Volver sobre una planta después de que el track venció puede crear otro ID.
- No existe todavía una métrica automática de tracking sobre video limpio.
- La prueba con televisor no reemplaza una caminata de campo con cámara y GPS.

## Próximo experimento autorizado

Preparar 20 fotogramas difíciles de `20161228_152329.mp4`, etiquetar todos los
centros visibles de maíz y mantener la sesión completa fuera de entrenamiento
hasta decidir formalmente su rol. Primero debe utilizarse como lote de
validación/revisión. No incorporar fotogramas aislados a `train` y luego evaluar
con el mismo video, porque produciría fuga temporal.

## Criterio para reemplazar V9

Un modelo nuevo solo se integra si, sobre fuentes completas no usadas para
entrenar:

1. aumenta recall de plantas pequeñas;
2. no aumenta de forma material los falsos positivos;
3. mantiene estable el conteo de IDs en el mismo video;
4. conserva un tiempo de respuesta aceptable en el teléfono;
5. tiene checkpoint, ONNX, métricas y tarjeta de modelo trazables.

