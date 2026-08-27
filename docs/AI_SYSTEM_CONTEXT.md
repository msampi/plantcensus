# Sowmetry - Contexto canónico del sistema para IA

## Acceso Google nativo y vinculación automática (1.22.0)

La primera activación requiere internet. Android muestra el selector nativo de cuentas de Google sin sacar al usuario de Sowmetry y envía el token de identidad al backend mediante HTTPS. El servidor verifica firma, audiencia y correo confirmado con Google. Si la identidad no existe, crea automáticamente el usuario con una prueba inicial; si existe, recupera su plan y vincula el teléfono. Después funciona offline hasta el vencimiento; al vencer bloquea nuevos recorridos pero conserva historial y exportación.

Validación real del 27 de agosto de 2026: la APK 1.21.0 mostró las cuentas
disponibles en el selector nativo y permitió ingresar con una cuenta nueva. Esto
confirmó el cliente OAuth Android, la verificación del token en producción, el alta
automática del usuario y la vinculación del dispositivo. Queda pendiente ampliar la
matriz de pruebas a cancelación, cuenta suspendida, vencimiento y recuperación sin red.

```yaml
document_type: system_context
project: Sowmetry
developed_by: IronMesh
document_version: 1.4
app_version: 1.22.0
status: experimental_prototype
primary_language: Spanish
target_scope: global_agriculture
last_updated: 2026-08-27
```

La versión 1.22.0 apunta a Android API 36 y genera un Android App Bundle firmado
para Google Play. También permite eliminar la cuenta desde Ajustes: después de
la eliminación confirmada por el servidor, Android borra recorridos, evidencias,
borradores y preferencias locales. La clave de carga vive fuera del repositorio
en la configuración privada del usuario y nunca debe incorporarse a Git.

## 1. Propósito

Sowmetry es una aplicación móvil experimental para registrar recorridos agrícolas y ejecutar análisis visual local durante el trabajo de campo. Combina cámara, ubicación, muestreo georreferenciado, historial y visualización de recorridos.

La marca visible cambió de PlantVision a Sowmetry en Android 1.5.0. El paquete actual es `com.sowmetry.app`; las preferencias `plantvision_*` y el esquema `plantvision.export.v1` conservan nombres históricos para no perder datos ni romper exportaciones existentes.

El producto proyectado es global, multilingüe y modular. La futura propuesta comercial contempla una plataforma base y módulos adquiribles por cultivo. Esa comercialización **todavía no está implementada**.

## 2. Estado real

### Implementado

- Aplicación Android nativa en Java.
- Cámara en vivo con Camera2.
- Preparación visual previa: la cámara abre sin analizar ni contar hasta que el
  operador pulsa `INICIAR RECORRIDO`.
- Corredor central de conteo: las bandas laterales siguen visibles para orientar
  la cámara, pero sus detecciones no llegan al tracker ni generan IDs.
- Inferencia local mediante ONNX Runtime.
- Detector experimental de centros de plantas de maíz mediante heatmap ONNX V9.
- Inferencia de alta resolución mediante sectores cuadrados solapados.
- Seguimiento temporal visual con IDs `P-001`, `P-002`, etc.
- Persistencia de la historia de cada ID dentro del recorrido.
- Conteos separados de plantas visibles y plantas únicas registradas.
- Evidencias visuales limitadas y asociadas a IDs.
- Revisión humana por ID y conteo corregido.
- Calibración manual y estimación experimental de distancia entre plantas visibles.
- Descarte confirmado de recorridos activos.
- Eliminación confirmada de recorridos guardados y sus evidencias.
- Control básico de iluminación y nitidez.
- Lotes y ficha agronómica local.
- Recorridos con pausa, continuación y finalización separadas.
- Registro GPS, distancia y trayectoria.
- Muestreo georreferenciado periódico.
- Mapa local de recorrido y mapa de calor experimental.
- Historial local de hasta 100 análisis.
- Borrador recuperable de un recorrido interrumpido.
- Resumen posterior al recorrido.
- Exportación JSON con esquema `plantvision.export.v1`.
- Modo diagnóstico opcional y local para pruebas de seguimiento.
- Exportación manual del último paquete diagnóstico en ZIP.

### Experimental o limitado

- El modelo activo no es un modelo agronómico comercial.
- El detector SSDLite de macetas permanece empaquetado como respaldo. Fue
  entrenado con 78 imágenes y 342 cajas y solo se considera válido para pruebas
  controladas con los recipientes fotografiados.
- Los IDs son temporales dentro de una ejecución. No representan identidad biológica permanente.
- Una planta que sale de cuadro y vuelve a entrar puede recibir un ID nuevo.
- Los umbrales de luz, nitidez y mapa de calor no están calibrados en campo.
- Las métricas no deben usarse todavía para decisiones agronómicas.
- La distancia entre plantas usa una referencia manual en el mismo plano y distancia en imagen; no compensa perspectiva ni profundidad.
- La distancia depende de la precisión GPS del teléfono.
- Los datos se guardan con `SharedPreferences`; no existe base de datos transaccional.

### Planeado, no implementado

- Backend, API, cuentas, organizaciones y sincronización.
- Web administrativa.
- Pagos, suscripciones y derechos por cultivo.
- Descarga y actualización remota de modelos.
- Internacionalización y unidades configurables.
- Modelos validados para maíz, trigo, soja, girasol u otros cultivos.
- iOS.
- Informes PDF agronómicos y exportación GeoJSON completa.

## 3. Repositorio

```text
plantvision/
├── dataset/                 # imágenes, etiquetas, fuentes de campo y datasets preparados
├── docs/                    # documentación del sistema y licencias
├── models/                  # checkpoints, resultados y modelos exportados
├── src/                     # preparación, entrenamiento y exportación de modelos
└── mobile/android/          # aplicación Android
```

El material original recibido para futuras pruebas se conserva y clasifica en
`dataset/field_sources/`. Su inventario, procedencia conocida, características
técnicas y función provisional están registrados en
`dataset/field_sources/manifest.json`. Los videos de una misma sesión deben
mantenerse agrupados al dividir entrenamiento, validación y prueba para evitar
resultados artificialmente optimistas por fotogramas casi idénticos.

Los entornos `.venv-*` y cachés locales no son código fuente y no deben documentarse como dependencias reproducibles.

## 4. Aplicación Android

Ruta: `mobile/android/`

```yaml
application_id: com.sowmetry.app
min_sdk: 26
target_sdk: 35
compile_sdk: 35
language: Java 17
abi: arm64-v8a
inference_runtime: ONNX Runtime Android 1.27.0
active_asset: app/src/main/assets/maize_center_heatmap_v10.onnx
launcher: HomeActivity
```

### Responsabilidades por clase

| Clase | Responsabilidad |
|---|---|
| `HomeActivity` | Inicio, navegación inferior, lotes, ficha agronómica, historial, ajustes, borrador pendiente y exportación. |
| `MainActivity` | Cámara, inferencia, recorrido, GPS, muestreo, control de calidad, tracking y guardado. |
| `AnalysisStore` | Serialización, historial local y exportación JSON. |
| `TrackMapActivity` | Render local de trayectoria y muestras coloreadas. |
| `WalkSummaryActivity` | Resumen inmediato al finalizar un recorrido. |
| `PlantReviewActivity` | Revisión de evidencias y clasificación manual de IDs. |

La interfaz se construye programáticamente. No hay layouts XML para las pantallas principales. Los recursos XML existentes son tema, colores e iconos vectoriales.

## 5. Flujo principal

```text
HomeActivity
  -> seleccionar/crear lote
  -> iniciar recorrido
  -> MainActivity
       -> pedir permisos
       -> abrir cámara
       -> mostrar corredor y esperar inicio manual
       -> cargar ONNX
       -> analizar fotogramas
       -> validar calidad
       -> segmentar y obtener componentes
       -> excluir detecciones fuera del corredor central
       -> asignar IDs temporales
       -> registrar muestras + GPS
       -> actualizar interfaz cada segundo y guardar borrador cada tres segundos
       -> pausar / continuar / finalizar
  -> guardar AnalysisStore.Record
  -> limpiar DraftStore
  -> WalkSummaryActivity
  -> TrackMapActivity o HomeActivity
```

## 6. Semántica de pausa y finalización

- Antes del primer inicio, la cámara funciona solo como vista previa para alinear
  el surco dentro del corredor.
- **Pausar** detiene análisis, tiempo efectivo, nuevas muestras y acumulación de distancia.
- Al pausar se elimina la máscara verde, pero se conservan las últimas métricas.
- **Continuar** retoma la misma sesión y el mismo identificador de recorrido.
- **Finalizar** pide confirmación, guarda foto y datos, elimina el borrador y abre el resumen.
- **Descartar** pide una segunda confirmación, elimina borrador y evidencias, y no crea historial.
- La flecha atrás durante un recorrido también solicita finalización; no debe cerrar silenciosamente.

No mezclar los conceptos de pausa y finalización en futuras modificaciones.

La eliminación desde Historial se activa manteniendo pulsada una tarjeta. Elimina el JSON, la foto de MediaStore y las evidencias internas. No es recuperable.

## 7. Modelo visual y seguimiento

Entrada ONNX activa: imagen RGB `384 x 384`, tensor `float32`, forma `[1, 3, 384, 384]`.

El modelo activo es `maize_center_heatmap_v10`. Android procesa todos los sectores
solapados de una misma captura, usa umbral 0,20 y fusiona picos a 2,5 % del lado
menor. La tarjeta canónica está en
`models/maize_center_heatmap_v10_hard_session/MODEL_CARD.md`.

En 1.12.9, antes del tracking se conservan únicamente detecciones cuyo centro esté
dentro del rectángulo visible de conteo. Horizontalmente ocupa `0.14` a `0.86`;
verticalmente comienza debajo de las guías superiores y termina antes del panel
inferior compacto. El resto de la cámara permanece visible como contexto para el
operador. Es una prueba de corredor fijo, no una detección automática de surcos ni
una geometría calibrada en el suelo.

En 1.13.0 se eliminan el cartel superior de recorrido y el botón permanente de
medición. Lote, estado, tiempo y alertas se muestran como una línea compacta en la
barra superior; Medición y Galería comparten el menú de herramientas inferior. El
corredor comienza inmediatamente debajo de la barra. Al pausar o volver desde segundo
plano se limpian cajas e IDs visibles, sin borrar la historia acumulada.

La salida es un heatmap. Android extrae máximos locales y crea cajas pequeñas
centradas en cada pico. `PlantTracker` estima una traslación común entre varias
plantas recientes, proyecta los tracks y asigna detecciones por costo. Un ID se
confirma después de dos observaciones y al menos 180 ms. En 1.13.5 la ventana de
asociación útil se redujo a 2 segundos, mientras la eliminación definitiva permanece
en 7 segundos. La prueba de 4 segundos de 1.13.4 fue descartada porque reutilizaba
los mismos IDs para plantas consecutivas durante el avance. No se reidentifican
tracks dormidos.

Solo se dibujan IDs observados en la escena actual; la historia confirmada se
mantiene en `Únicas`. El tracker no utiliza embedding aprendido, flujo óptico,
profundidad ni homografía. Puede fragmentar identidades con movimientos rápidos,
rotación, escala, perspectiva fuerte u oclusiones.

## 8. Calidad de captura

Antes de aceptar una muestra se calcula:

- Luminancia media.
- Diferencia horizontal media como aproximación de nitidez.

Estados actuales:

- `POCA LUZ` si luminancia menor a 45.
- `EXCESO DE LUZ` si luminancia mayor a 225.
- `IMAGEN BORROSA` si la nitidez cae por debajo del 45 % de la mediana móvil
  reciente, una vez reunidas al menos cinco observaciones.
- `CAPTURA CORRECTA` en los demás casos.

Una captura no válida puede analizarse visualmente, pero no se agrega como
muestra georreferenciada ni como evidencia. Desde 1.8.2, una advertencia de
nitidez no interrumpe las cajas ni los IDs visibles.

## 9. GPS y muestreo

- GPS tiene tres estados: sin GPS, buscando y activo.
- Activo requiere una ubicación real con menos de dos minutos de antigüedad.
- Durante el recorrido se solicitan actualizaciones cada 1,5 segundos y 2 metros cuando GPS está disponible.
- Se rechazan posiciones con precisión peor a 40 metros.
- Movimientos menores a 2 metros no suman distancia.
- Saltos mayores a 100 metros tampoco suman distancia.
- Las muestras visuales se guardan como máximo cada 3 segundos.

El mapa de calor usa cobertura experimental:

- Menor a 8: verde.
- 8 a 19: amarillo.
- 20 o mayor: rojo.

Estos límites deben calibrarse con datos reales.

## 10. Modelo de datos local

### Historial

`SharedPreferences`: `plantvision_data`

Clave: `analyses`

Registro lógico:

```json
{
  "id": "uuid",
  "timestamp": 0,
  "lot": "Lote Norte",
  "plants": "12",
  "coverage": "8%",
  "imageUri": "content://...",
  "durationSeconds": 120,
  "distanceMeters": 245.5,
  "latitude": -0.0,
  "longitude": -0.0,
  "route": "[[lat,lon], ...]",
  "samples": "[{...}, ...]",
  "plantTracks": "[{...}, ...]",
  "uniquePlants": 0,
  "evidence": "[{...}, ...]",
  "reviews": "{\"1\":\"correct\"}",
  "correctedPlants": 0,
  "modelVersion": "potted_ssdlite_v1",
  "syncStatus": "local"
}
```

`route` y `samples` están guardados actualmente como JSON serializado dentro del JSON principal. Una API futura debería normalizarlos como arrays reales.

### Muestra georreferenciada

```json
{
  "timestamp": 0,
  "latitude": -0.0,
  "longitude": -0.0,
  "plants": 0,
  "coverage": 0,
  "accuracy": 0,
  "plantIds": [1, 2, 3]
}
```

### Historia de planta temporal

```json
{
  "id": 1,
  "firstSeen": 0,
  "lastSeen": 0,
  "observations": 0,
  "latitude": -0.0,
  "longitude": -0.0,
  "maxAreaPercent": 0.0,
  "lastBox": [0.0, 0.0, 1.0, 1.0]
}
```

`uniquePlants` significa IDs únicos asignados por el tracker durante ese recorrido. Puede sobrecontar plantas que salen completamente de cámara y reaparecen.

### Evidencia visual

Se guardan como máximo 20 imágenes internas por recorrido, separadas por al menos cinco segundos. Cada evidencia contiene ruta local, timestamp, IDs visibles y cajas normalizadas por ID. La revisión muestra un recorte del ID seleccionado.

La compresión JPEG de evidencias se ejecuta en una cola de fondo independiente para no bloquear la cámara. Solo puede existir una evidencia pendiente, evitando acumulación de trabajo si el dispositivo está ocupado.

Estados de revisión: `correct`, `false_positive`, `duplicate` y `uncertain`. El conteo corregido resta falsos positivos y duplicados del total bruto; los inciertos permanecen incluidos y señalados.

### Borrador

`SharedPreferences`: `plantvision_draft`

Contiene un único recorrido activo con `id`, `lot`, `duration`, `distance`, `route`, `samples`, `plantTracks`, `evidence` y `updatedAt`.

## 11. Exportación

La aplicación crea un archivo JSON mediante el selector de documentos de Android.

```json
{
  "schema": "plantvision.export.v1",
  "exportedAt": 0,
  "analyses": []
}
```

No modificar el significado de campos publicados sin crear una nueva versión del esquema.

## 12. Dataset y entrenamiento

El banco de maíz de campo para etiquetado está en
`dataset/maize_field_labeling/`. Actualmente contiene 259 imágenes físicas
distribuidas en 161 de entrenamiento, 33 de validación y 65 de prueba. La política
canónica exige separar videos completos por sesión y excluir `uncertain_cluster`
del entrenamiento. Label Studio lo presenta como el
proyecto `Sowmetry - Maíz de campo` (proyecto 3). La etiqueta principal es
`maize_seedling`; `uncertain_cluster` conserva grupos visualmente inseparables y no
debe convertirse automáticamente en una planta individual durante el entrenamiento.

Scripts principales:

- `src/prepare_maize_field_labeling.py`
- `src/setup_maize_label_studio.py`
- `src/prepare_dataset.py`
- `src/prepare_chard_seedlings.py`
- `src/prepare_weedsgalore.py`
- `src/train_chard_mobile.py`
- `src/train_maize_segmentation.py`
- `src/train_ssdlite.py`
- `src/export_chard_onnx.py`

Modelos y resultados se guardan en `models/`. Consultar cada `MODEL_CARD.md` antes de usar un modelo.

El modelo móvil activo es el heatmap de maíz V9. El detector de macetas permanece
como asset de respaldo y no debe confundirse con el modelo activo.

## 13. Restricciones de producto

1. Mantener funcionamiento offline como requisito central.
2. No afirmar precisión agronómica sin validación documentada.
3. Mantener trazabilidad de dataset, licencia y modelo.
4. No mezclar IDs temporales con identidad persistente de plantas.
5. Preservar datos existentes al cambiar el esquema.
6. No incorporar pagos como condicionales dispersos. Usar derechos o `entitlements`.
7. Separar plan, cultivo adquirido, modelo descargado y función habilitada.
8. Diseñar identificadores internos en inglés y traducir solo la interfaz.

## 14. Dirección comercial futura

```text
User
└── Organization
    └── Farm
        └── Field
            └── Season
                └── Walk
```

Entitlements propuestos:

```text
core.field_walks
core.local_history
feature.cloud_sync
feature.heatmaps
feature.pdf_reports
crop.maize
crop.wheat
crop.sunflower
crop.soybean
```

No implementar compras reales hasta definir backend, restauración de compras, licencias offline y reglas de Google Play/iOS.

## 15. Trabajo prioritario

1. Prueba exterior real de GPS, mapa de calor e IDs.
2. Validación y reducción del doble conteo de IDs en campo.
3. Pruebas automatizadas del tracker, historias y serialización.
4. Migración de almacenamiento a Room antes de sincronización.
5. Internacionalización y unidades.
6. Modo de recolección de banco de imágenes.
7. Dataset y modelo agrícola real.
8. Contrato de API y cola de sincronización idempotente.

## 15.1 Banco de pruebas de identidad

Existe un banco reproducible en `dataset/tracking_benchmark/` y un evaluador en
`src/evaluate_static_scene_tracking.py`. La escena de referencia tiene cinco macetas
y cinco grabaciones tomadas con versiones 1.8.0 a 1.10.0.

La línea base del 24 de agosto de 2026 pasa 1 de 5 videos y tiene un error absoluto
medio de 2,6 objetos. Esto confirma que la identidad persistente todavía es
experimental. No integrar un nuevo tracker como definitivo por superar un solo video.

Las grabaciones actuales incluyen la interfaz dibujada. La siguiente captura de
diagnóstico debe registrar video limpio y detecciones por frame para separar errores
del detector, del movimiento de cámara y de la asociación de IDs.

Desde Android 1.11.0, Ajustes permite activar un modo diagnóstico para el siguiente
recorrido. Está desactivado por defecto y no transmite información. Guarda fotogramas
limpios de cámara cada 500 ms y eventos JSONL con detecciones, cajas asignadas a IDs,
calidad, cobertura, GPS y orientación del teléfono. Al finalizar o descartar genera un
ZIP interno que el usuario puede exportar desde Ajustes o el menú principal.

La prueba diagnóstica inicial contenía seis macetas reales. Android 1.11.1 descarta
cajas individuales que ocupan más del 10 % del fotograma normalizado, porque el modelo
las estaba generando sobre muebles y grandes zonas del fondo. Una identidad nueva en
una escena ya estable requiere siete coincidencias distribuidas durante al menos 0,9
segundos, en lugar de doce durante 3,5 segundos. El inicio exige cinco coincidencias y
0,65 segundos. El diagnóstico también exporta la confianza de cada detección.

El segundo diagnóstico de 1.11.1 produjo 45 fotogramas limpios. Se seleccionaron 23
fotogramas alternados para etiquetado manual en el proyecto 2 de Label Studio, tareas
176 a 198. Sus nombres comienzan con `DIAG_RETRAIN_`. Esta secuencia se fuerza a
`train`; las divisiones históricas se conservan por nombre y el ZIP completo sigue
siendo la prueba independiente de reproducción.

## 16. Cómo debe actuar otra IA

Antes de modificar Sowmetry:

1. Leer este documento y `CODE_GUIDE.md`.
2. Leer `PRODUCT_VISION_LEGACY_INSIGHTS.md` cuando el cambio afecte detección,
   dataset, surcos, conteo, espaciamiento, variabilidad o dirección del producto.
3. Inspeccionar el código real; este documento no reemplaza la verificación.
4. Distinguir implementado, experimental y planeado.
5. Preservar compatibilidad con los datos locales existentes.
6. Incrementar `versionCode` y `versionName` al entregar un APK.
7. Compilar y verificar firma antes de declarar una versión lista.
8. No presentar el prototipo como herramienta agronómica validada.
9. Actualizar documentación cuando cambie arquitectura o datos.
