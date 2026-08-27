# Sowmetry - Guía humana del código

Versión explicada: **Android 1.22.0**.

## Sincronización

- `SyncClient.java`: token privado, red en segundo plano y envío HTTPS.
- `AnalysisStore.java`: exportación `plantvision.export.v1` y estado local/sincronizado.
- `HomeActivity.java`: selector nativo de cuenta Google, estado de acceso y perfil.

La falta de red nunca debe bloquear el análisis local.

La primera activación sí exige conexión. Android abre el selector nativo de cuentas, solicita un token de identidad para el cliente web del servidor y lo envía por HTTPS. El backend valida el token con Google, crea la cuenta si no existe, vincula el teléfono y devuelve plan, perfil y vencimiento. Cuando vence, no elimina datos y sólo impide iniciar nuevos recorridos.

La prueba manual de Android 1.21.0 confirmó ingreso con una cuenta Google nueva sin
abrir el navegador. El usuario apareció mediante alta automática y la aplicación
continuó a la pantalla principal. El inicio nativo utiliza el cliente Android
restringido por `com.sowmetry.app` y la firma de la APK; el ID token se solicita para
el cliente web que el backend usa como audiencia. No intercambiar ambos IDs.

Para Google Play, `mobile/android/app/build.gradle` usa API 36 y carga la firma
release desde `~/.config/sowmetry/keystore.properties`. El AAB no debe firmarse
con la clave debug. `SyncClient.deleteAccount` llama al endpoint autenticado de
eliminación y sólo borra los datos locales después de una confirmación exitosa.

## Qué es este proyecto

Sowmetry es un prototipo móvil de agricultura inteligente. El usuario crea un lote, inicia un recorrido, apunta la cámara hacia la vegetación y la aplicación registra resultados visuales junto con tiempo y ubicación.

La atribución institucional visible es **“Sowmetry, desarrollado por IronMesh”**.

Desde la versión 1.5.0, Sowmetry es la marca visible. El paquete actual es `com.sowmetry.app`; las preferencias locales y el esquema de exportación mantienen nombres históricos para preservar los recorridos existentes.

El objetivo actual no es emitir una recomendación agronómica. El objetivo es validar la experiencia completa: captura, análisis local, seguimiento visual, georreferenciación, historial y exportación.

## Qué puede hacer hoy

1. Crear lotes y completar una ficha agronómica.
2. Iniciar un recorrido desde la Home.
3. Analizar la cámara sin enviar imágenes a internet.
4. Dibujar vegetación detectada y asignar IDs temporales.
5. Avisar por poca luz, exceso de luz o desenfoque.
6. Pausar y continuar sin finalizar el recorrido.
7. Guardar GPS, distancia, muestras y mapa de calor.
8. Recuperar un recorrido interrumpido.
9. Consultar historial y exportar JSON.
10. Separar plantas visibles ahora de IDs únicos registrados en el recorrido.
11. Guardar evidencias limitadas y revisar manualmente cada ID.
12. Descartar recorridos activos y eliminar registros del historial con confirmación.
13. Calibrar una referencia conocida y estimar separaciones visibles en centímetros.

## Medición experimental entre plantas

El botón `MEDIR` solicita la longitud de una referencia colocada en el mismo plano que las plantas. El usuario toca sus dos extremos y la interfaz obtiene una escala aproximada de píxeles por centímetro. Las detecciones se ordenan sobre la dirección de esa referencia y se muestran separaciones consecutivas y un promedio.

Desde 1.8.3 el primer toque se confirma con un mensaje y el segundo se valida
antes de activar la escala. La guía completa permanece visible 1,1 segundos
como confirmación y después desaparece. La app conserva internamente la escala
y dirección durante dos minutos, selecciona la hilera paralela más densa, mide
desde el centro inferior de cada caja y suaviza las distancias por par de IDs.
Al tocar nuevamente `MEDICIÓN` se puede conservar, recalibrar o desactivar.

Esta medición depende de la perspectiva, la posición de la referencia y la calidad de las detecciones. Solo enlaza detecciones alineadas aproximadamente con la referencia, ignora las zonas cubiertas por la interfaz y solicita recalibrar después de 30 segundos. No utiliza profundidad real y todavía no debe considerarse una medición agronómica validada.

## Lo más importante antes de tocar el código

El modelo activo es un heatmap experimental de centros de maíz V9. El detector
de recipientes se conserva como respaldo, pero ya no dirige el análisis de maíz.
V9 no es un detector agronómico comercial y todavía omite plantas pequeñas o
poco contrastadas y genera falsos positivos.

Los IDs `P-001`, `P-002`, etc. sirven para seguir una forma visual durante algunos fotogramas. Si una planta sale de cámara y vuelve, puede recibir otro ID.

## Mapa mental de la aplicación

```text
Home
├── Inicio
├── Lotes
├── Analizar / iniciar recorrido
├── Historial
└── Ajustes

Recorrido
├── Cámara
├── Modelo local
├── Calidad de imagen
├── IDs temporales
├── GPS
├── Muestras
├── Pausa / continuar
└── Finalizar

Resultado
├── Resumen
├── Fotografía
├── Trayecto
└── Mapa de calor
```

## Dónde está cada cosa

### `HomeActivity.java`

Es la puerta de entrada. Construye la interfaz principal, administra pestañas, lotes e historial. También muestra un recorrido pendiente si la aplicación se interrumpió.

Los lotes se guardan en preferencias de la propia actividad. La ficha agronómica se representa temporalmente como una cadena separada por ` • `. Esta solución es suficiente para el prototipo, pero deberá migrarse a objetos y base de datos.

### `MainActivity.java`

Es el núcleo del prototipo. Contiene varias responsabilidades:

- Apertura y cierre de Camera2.
- Ciclo de análisis.
- Carga del modelo ONNX.
- Segmentación y conteo.
- Control de calidad.
- Seguimiento temporal de plantas.
- Ubicación y distancia.
- Muestreo del recorrido.
- Guardado de fotografía y resultado.

Es un archivo grande porque el prototipo creció rápidamente. Antes de una versión comercial conviene dividirlo en servicios o componentes: cámara, inferencia, tracking, sesión y almacenamiento.

### `AnalysisStore.java`

Guarda el historial como un arreglo JSON dentro de `SharedPreferences`. El registro más nuevo se coloca primero y se conservan como máximo 100.

También produce la exportación `plantvision.export.v1`.

### `DraftStore.java`

Guarda un único recorrido en curso. Se actualiza periódicamente para que una llamada o cierre de aplicación no destruya todo el trabajo.

Cuando un recorrido se finaliza y guarda correctamente, el borrador se elimina.

### `TrackMapActivity.java`

Dibuja el recorrido sin usar un proveedor externo de mapas. Ajusta las coordenadas al espacio disponible y superpone círculos de color según la cobertura de cada muestra.

Los colores actuales son orientativos, no límites agronómicos validados.

### `WalkSummaryActivity.java`

Es la pantalla que aparece después de finalizar. Resume tiempo, distancia, muestras y último resultado, y ofrece acceso al mapa.

### `PlantReviewActivity.java`

Permite recorrer los IDs registrados, mostrar un recorte de evidencia y clasificarlos como correctos, falsos positivos, duplicados o inciertos. Cada cambio actualiza el conteo corregido del historial.

## Cómo funciona un recorrido

1. El usuario selecciona un lote.
2. `HomeActivity` abre `MainActivity` con `walk_mode=true` y el nombre del lote.
3. La cámara abre como vista previa y muestra un corredor central.
4. El operador alinea el surco y pulsa `INICIAR RECORRIDO`.
5. Cada fotograma se reduce y pasa al modelo.
6. Se calcula calidad de imagen y se excluyen las detecciones laterales.
7. Solo las detecciones dentro del corredor llegan al tracker.
8. El tracker asigna IDs y actualiza la historia persistente de cada uno.
9. Cada tres segundos, si la calidad y el GPS son aceptables, se guarda una muestra.
10. Cada segundo se actualiza la interfaz y cada tres segundos se persiste el borrador.
11. Al finalizar se guarda fotografía, registro y resumen.

## Corredor de conteo experimental

Desde 1.12.7, el recorrido no comienza automáticamente al abrir la cámara. Las
bandas laterales oscuras permiten ver plantas de otros surcos antes de que entren
en el área válida. En 1.12.9 el corredor se amplió al 72 % central de la imagen
(`x = 0.14` a `x = 0.86`), dejando un 14 % excluido y visible en cada lateral.
También posee límites superior e inferior: la parte cubierta por indicadores o por
el panel inferior no puede producir IDs ni modificar el conteo.

El modelo todavía procesa la captura completa, pero el filtro espacial se aplica
antes del tracker: una detección lateral no recibe ID, no aumenta `Visibles` ni
`Únicas` y no entra en muestras o evidencias. El ancho es fijo en esta primera
prueba; todavía no representa una banda de suelo corregida por perspectiva.

El panel inferior se redujo de 225 a 145 dp. Conserva `Visibles`, `Únicas`,
`Cobertura`, GPS, muestras, distancia, inicio/pausa, finalización y accesos laterales,
pero deja una superficie mayor de cámara utilizable.

Desde 1.13.0, la franja grande de estado y el botón superior `MEDIR` ya no ocupan
la cámara. El lote, pausa, tiempo y alertas aparecen debajo de la marca dentro de la
barra superior. El botón `•••` abre Medición o Galería. Las cajas visibles se limpian
al pausar y al regresar desde segundo plano, mientras `Únicas` conserva el acumulado.

## Pausar no es finalizar

Esta distinción ya causó errores de experiencia y debe preservarse:

- Pausar conserva la sesión y permite continuar.
- Pausar limpia la máscara verde, pero mantiene los últimos números.
- Finalizar solicita confirmación y crea el registro definitivo.
- Descartar solicita una segunda confirmación, elimina borrador y evidencias, y no crea un registro.
- Mientras está pausado no deben aumentar tiempo efectivo, distancia ni muestras.

En Historial, mantener pulsada una tarjeta abre la eliminación definitiva. También se elimina la fotografía asociada y las evidencias privadas. Esta acción no tiene papelera.

## Cómo funciona la detección

El modelo produce un mapa de probabilidad de centros. La app procesa sectores
cuadrados solapados de una misma captura, conserva picos con confianza mínima
0,18 y fusiona picos cercanos. Las cajas pequeñas resultantes se entregan al
tracker.

El tracker reconstruye una escena coherente con todos los sectores de una
misma captura. Estima la traslación común de varias plantas recientes, proyecta
los tracks y asigna cajas por costo. Un ID se confirma tras dos observaciones y
180 ms. Solo se dibujan IDs observados actualmente; la historia confirmada se
conserva para el total de plantas únicas. Tiene limitaciones cuando:

- Dos plantas se cruzan visualmente.
- La cámara se mueve muy rápido.
- Hay oclusiones largas.
- La segmentación une varias plantas.
- Una planta sale completamente y vuelve a entrar.

En 1.13.3 se restauró el comportamiento de seguimiento de 1.13.0. La prueba de
reidentificación de tracks dormidos incluida temporalmente en 1.13.1 y 1.13.2 se
descartó después de observar menor estabilidad aparente en videos reales. El
umbral y el modelo de detección no fueron modificados durante esa prueba.

La prueba de 4 segundos de 1.13.4 se descartó al comprobar que plantas consecutivas
heredaban IDs anteriores y el total de `Únicas` se detenía. En 1.13.5 la asociación
geométrica se limita a 2 segundos. El track sigue eliminándose a los 7 segundos y
no existe recuperación por apariencia después de dormir.

## Cómo funciona el GPS

El permiso no significa que el GPS esté activo. La interfaz distingue:

- Sin GPS.
- Buscando.
- GPS activo.

Solo se acepta una posición reciente y razonablemente precisa. El sistema ignora movimientos mínimos y saltos extremos para no inflar la distancia.

## Datos que se guardan

Cada recorrido tiene un UUID, lote, fecha, tiempo, distancia, ubicación final, ruta, muestras, historias de IDs, fotografía, versión del modelo y estado de sincronización.

Cada muestra incluye los IDs visibles en ese momento. La historia de un ID conserva primera y última detección, cantidad de observaciones, última posición válida, caja final y tamaño máximo aproximado.

Las evidencias se guardan dentro del almacenamiento privado de la aplicación. Se limita la captura a 20 imágenes por recorrido y un intervalo mínimo de cinco segundos. Si se desinstala la app, esas evidencias internas pueden perderse.

La compresión de evidencias se hace en segundo plano y sin acumular trabajos pendientes. El analizador reutiliza sus buffers de píxeles y mantiene un ritmo estable para reducir pausas y presión de memoria sin cambiar el modelo ni sus umbrales.

El estado actual es `local`. Todavía no existe servidor.

Las imágenes nuevas se guardan en `Pictures/Sowmetry` mediante MediaStore. Las fotografías creadas antes del cambio de marca permanecen en `Pictures/PlantVision`; el historial conserva sus URI y no necesita migrarlas.

## Cómo compilar

Desde `mobile/android/`:

```bash
./gradlew assembleDebug --offline --no-daemon
```

El APK queda en:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Antes de entregar una versión:

1. Actualizar `versionCode` y `versionName` en `app/build.gradle`.
2. Compilar desde cero cuando el cambio sea importante.
3. Verificar que `aapt dump badging` muestre la versión esperada.
4. Verificar la firma con `apksigner verify`.
5. Instalar sobre la versión anterior y comprobar que conserva datos.

## Entrenamiento y modelos

La carpeta `src/` contiene scripts de preparación, entrenamiento y exportación. La carpeta `models/` conserva checkpoints y resultados.

El experimento `potted_ssdlite` detecta plantines con cajas y aplica un umbral
de confianza de 0,30 y NMS IoU 0,15. Está integrado desde Android 1.8.0 para
validar conteo, seguimiento y medición entre macetas, pero las imágenes
correlacionan fuertemente el plantín con su recipiente. Su métrica de prueba no
representa rendimiento en un cultivo extensivo.

Antes de reemplazar el modelo Android:

1. Leer su `MODEL_CARD.md`.
2. Confirmar licencia del dataset y del código.
3. Verificar entrada y salida ONNX.
4. Probar el modelo fuera del teléfono.
5. Medir rendimiento y memoria en el dispositivo.
6. Actualizar `modelVersion` en los registros.

No reemplazar un archivo ONNX solamente porque “parece mejor” en algunas imágenes.

## Problemas conocidos

- No hay pruebas automatizadas.
- `MainActivity` concentra demasiadas responsabilidades.
- `SharedPreferences` no es adecuado para muchos recorridos.
- Ruta y muestras se guardan como texto JSON anidado.
- La ficha del lote no tiene un esquema estable.
- Los IDs ya se persisten, pero todavía pueden duplicarse cuando una planta sale y vuelve a entrar.
- La compensación de movimiento solo modela traslación; no modela perspectiva,
  profundidad, rotación o escala completa.
- No hay migraciones de datos formales.
- No existe monitoreo de errores en producción.
- La interfaz todavía tiene textos escritos directamente en español.

## Refactor recomendado

```text
app/
├── camera/       CameraController
├── inference/    ModelRunner, QualityEvaluator
├── tracking/     PlantTracker
├── walk/         WalkSession, WalkRecorder
├── location/     LocationRecorder
├── data/         Room entities, repositories, migrations
├── domain/       Field, Season, Crop, Walk, Sample
├── ui/           pantallas y componentes
└── sync/         cola futura de sincronización
```

No es necesario hacer todo el refactor en una sola entrega. Priorizar almacenamiento y sesión antes de conectar una web.

## Preparación para comercialización global

El modelo conceptual futuro debe separar:

- Plan contratado.
- Funciones habilitadas.
- Cultivos adquiridos.
- Modelos descargados.

Ejemplo:

```json
{
  "plan": "professional",
  "entitlements": [
    "core.field_walks",
    "feature.heatmaps",
    "crop.maize"
  ]
}
```

El nombre traducido puede ser “Maíz”, “Corn” o “Milho”, pero el código interno debe seguir siendo `crop.maize`.

## Qué probar en campo

- Cambio real de Buscando a GPS activo.
- Distancia comparada con una referencia.
- Cantidad de puntos y muestras.
- Mapa de calor después de caminar.
- IDs al mover la cámara lentamente.
- IDs cuando una planta sale y vuelve.
- Pausa y continuación.
- Interrupción por llamada o cambio de aplicación.
- Temperatura, batería y fluidez.
- Luz intensa, sombra y desenfoque.

Anotar teléfono, condiciones, duración y resultado de cada prueba.

## Evaluación reproducible del tracker

Ejecutar desde la raíz:

```bash
.venv-training/bin/python src/evaluate_static_scene_tracking.py
```

Los resultados quedan en `dataset/tracking_benchmark/results/`. Revisar juntos el
`summary.json` y los videos `*_replay.mp4`. El conteo correcto de la escena actual es
cinco. La prueba debe correrse completa antes de trasladar cambios al código Android.

El evaluador actual usa OpenCV para extraer los rectángulos verdes de grabaciones de
pantalla y estimar el movimiento del fondo. No confundir esa extracción auxiliar con
el detector del producto. La evolución correcta es exportar desde Android video
limpio, detecciones, poses e IDs con sus marcas de tiempo.

### Modo diagnóstico Android

En Ajustes, “Modo diagnóstico” se activa únicamente para pruebas de campo. Durante el
recorrido, `DiagnosticRecorder` guarda un fotograma limpio cada 500 ms y una secuencia
`events.jsonl` con detecciones, IDs visibles, calidad, cobertura, GPS y orientación.
El registro es local, está desactivado por defecto y no modifica el historial normal.

Al finalizar o descartar el recorrido se genera un ZIP. Puede copiarse fuera del
teléfono mediante “Exportar último diagnóstico”. El paquete puede contener imágenes y
coordenadas: no debe compartirse sin autorización del responsable de la prueba.

## Regla final

Sowmetry debe seguir siendo útil sin internet y honesto sobre sus resultados. La prioridad no es agregar muchas pantallas: es producir datos confiables, trazables y comprensibles.
