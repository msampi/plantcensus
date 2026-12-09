# PlantCensus - Memoria de visión del producto y aprendizajes históricos

```yaml
document_type: product_memory
status: canonical_plantcensus_synthesis
idea_sources_reviewed:
  - "Visión Artificial aplicada al conteo de plantas v1.2"
  - "Visión Artificial aplicada al conteo de plantas v1.2 - edición original de 17 páginas con figuras"
  - "Forestal - Comentarios v01"
source_period: 2017-2018
source_role: "historical idea material only; not a specification or authority"
reviewed_for: PlantCensus
review_date: 2026-08-24
```

## 1. Decisión central recuperada

La entidad que PlantCensus debe localizar, contar y seguir es **la planta correcta del
cultivo**, no su recipiente ni una región verde genérica.

Las macetas fueron útiles para probar cámara, inferencia, cajas, IDs y medición, pero
no forman parte del problema agrícola. El modelo experimental de macetas se conserva
solo como banco técnico y no debe orientar el modelo definitivo.

El color verde es una señal visual valiosa para proponer regiones candidatas, pero no
define por sí solo a la planta correcta. También son verdes las malezas, plantas de
otro surco y partes del fondo. La decisión final debe combinar:

- apariencia de la plántula del cultivo;
- etapa fenológica y forma esperada;
- pertenencia geométrica al surco analizado;
- continuidad temporal entre fotogramas;
- contexto del cultivo seleccionado por el usuario.

## 2. Problema agrícola original

El proyecto histórico buscaba reconocer plántulas aproximadamente quince días después
de la siembra para estimar calidad de implantación y expectativas iniciales del cultivo.
Su alcance conceptual incluía:

1. Detectar plántulas entre suelo y rastrojo.
2. Contarlas linealmente por surco.
3. Georreferenciar el relevamiento.
4. Estimar la posición longitudinal de cada planta dentro del surco.
5. Medir espaciamiento.
6. Identificar plantas dobles o múltiples.
7. Describir variabilidad espacial, tamaño, forma y coloración.
8. Exportar resultados para análisis agronómico.

El documento proponía relevamientos a 15-20 km/h. Esto se conserva como aspiración
para plataformas montadas y cámaras controladas, no como requisito inmediato de una
aplicación operada a mano.

## 3. Flujo de captura agrícola

### Orientación

La captura debe avanzar paralela a las líneas de siembra. Antes de analizar, la app
deberá reconocer o permitir seleccionar los surcos válidos. El conteo se limita a esas
bandas y no a toda región verde visible.

### Región de trabajo

La cantidad de surcos simultáneos depende de altura, campo visual, resolución y tamaño
aparente de las plantas. Agregar surcos eleva cobertura, pero reduce detalle y aumenta
errores de asociación y medición.

La interfaz futura debe permitir seleccionar uno o varios bloques de surcos y advertir
cuando un desplazamiento transversal hace desaparecer el bloque elegido o incorpora
un surco vecino.

### Calidad y flexibilidad

El sistema debe equilibrar exactitud y facilidad de uso. No alcanza con exigir video
perfecto: debe guiar al usuario con información accionable sobre velocidad, altura,
ángulo, estabilidad, luz y enfoque.

## 4. Resultados agronómicos que aportan valor

### 4.1 Conteo por surco

Cada planta válida se cuenta una sola vez dentro de su surco. El resultado debe incluir
longitud o superficie efectivamente observada, plantas contadas, densidad estimada y
calidad/confianza del relevamiento.

### 4.2 Espaciamiento

Una vez ordenadas las plantas sobre el eje del surco, calcular:

- distancias consecutivas;
- media y desvío estándar;
- coeficiente de variación: `CV = desvío estándar / media * 100`;
- distribución e intervalos;
- vacíos y agrupamientos según reglas específicas del cultivo.

La medición exige escala, perspectiva y plano de suelo. GPS de teléfono no alcanza para
ubicar plantas individuales. Se necesitará calibración visual, altura/pose conocida,
AR/depth cuando exista, o una referencia física y geometría controlada.

### 4.3 Plantas dobles o múltiples

Dos emergencias extremadamente próximas no deben fusionarse en una sola planta. Esta
es una razón para preferir detección por instancia o segmentación de instancias sobre
una simple máscara verde agregada.

### 4.4 Variabilidad espacial

Medir desplazamiento lateral respecto del eje del surco, zonas con faltantes, cambios
de densidad y patrones de implantación. Los mapas deben representar la unidad y
resolución reales del muestreo, sin aparentar precisión centimétrica inexistente.

### 4.5 Variabilidad de desarrollo

Registrar tamaño y forma relativos dentro de una misma variedad, fecha, lote y
condición de captura. Comparar plantas vecinas puede permitir detectar crecimiento
retrasado, adelantado o irregular, pero no diagnosticar automáticamente su causa.

### 4.6 Coloración foliar

El RGB puede clasificar diferencias relativas de tonalidad y alertar anomalías. No
debe concluir por sí solo deficiencia nutricional, enfermedad, pH, compactación,
calidad de semilla, profundidad o estrés hídrico. Esas causas son hipótesis para un
profesional y requieren calibración de color, iluminación controlada y datos externos.

Dos salidas futuras son útiles:

- agrupamiento relativo de tonalidades dentro del relevamiento;
- clasificación en rangos agronómicos predefinidos y validados por cultivo.

## 5. Uso de sensores y controles previos

Ideas históricas que siguen vigentes:

- Recuperar una sesión interrumpida y comprobar su consistencia.
- Verificar espacio disponible antes de iniciar una captura diagnóstica o extensa.
- Advertir batería insuficiente y temperatura elevada.
- Confirmar que GPS está habilitado y esperar una posición reciente.
- Registrar GPS con una frecuencia proporcional al tipo de muestreo.
- Usar acelerómetro, giroscopio y orientación para evaluar estabilidad y pose.
- Emitir avisos visuales, sonoros o hápticos cuando el movimiento invalide la captura.
- Medir iluminación con imagen y, cuando sea útil, con sensor ambiental.

Ideas que necesitan actualización:

- No depender de tarjeta SD: usar almacenamiento administrado por Android/iOS.
- La “vida útil de batería” no es un requisito de primera etapa; nivel, temperatura y
  consumo durante el recorrido sí lo son.
- Android primero continúa siendo razonable, pero la arquitectura debe separar dominio
  e inferencia para facilitar iOS.

## 6. Modelo conceptual propuesto para PlantCensus

```text
Crop module
  -> expected plant class and growth stage
Camera frame
  -> quality and motion gate
  -> vegetation candidate proposal
  -> crop seedling detector / instance segmenter
  -> row detection and valid-work-area filter
  -> temporal association and persistent ground map
  -> count, spacing, doubles and variability
  -> georeferenced sample with uncertainty
```

### Por qué dos niveles visuales

1. La señal verde puede localizar candidatos rápidamente y descartar gran parte del
   suelo y rastrojo.
2. Un modelo de cultivo decide si el candidato es la planta correcta.
3. La geometría del surco elimina plantas pertenecientes a bloques no seleccionados.
4. El tracker mantiene identidad; no debe inventar una planta que el detector nunca
   sostuvo con evidencia suficiente.

En suelos con cultivo y malezas verdes, segmentar “verde” solamente no resuelve el
problema. Deben existir negativos difíciles y, según el producto, clases explícitas
como `crop_seedling`, `broadleaf_weed`, `grass_weed` y `uncertain`.

## 7. Nueva política de dataset

### Unidad de etiqueta

Para el próximo experimento, etiquetar **hojas y tallo visibles del plantín**, con una
caja ajustada o máscara de instancia. No incluir maceta, tierra ni sombra.

### Datos necesarios

- plantas del cultivo correctas;
- distintas edades y tamaños;
- rastrojo, suelo húmedo/seco, sombra y reflejos;
- desenfoque y movimiento reales;
- plantas parcialmente ocluidas o fuera de cuadro;
- plantas dobles;
- malezas verdes parecidas;
- imágenes negativas sin cultivo;
- distintas cámaras, alturas, orientaciones y condiciones solares.

### Separación de datos

Ráfagas y videos completos deben permanecer en una única división. La prueba principal
debe hacerse sobre recorridos nunca utilizados para entrenamiento. No usar fotogramas
casi idénticos en entrenamiento y prueba.

### Estado de las etiquetas anteriores

Las etiquetas de “maceta completa con plantín” no son compatibles con el nuevo objetivo
y no deben mezclarse como si fueran equivalentes. Las imágenes pueden reutilizarse,
pero deben reetiquetarse alrededor del tejido vegetal.

## 8. Datos que debe conservar cada observación

```json
{
  "timestamp": 0,
  "crop": "crop.maize",
  "growthStage": "emergence",
  "rowId": "row-1",
  "trackId": "P-001",
  "class": "crop_seedling",
  "confidence": 0.0,
  "bbox": [0.0, 0.0, 0.0, 0.0],
  "groundPoint": [0.0, 0.0],
  "greenMetrics": {},
  "gps": {},
  "devicePose": {},
  "quality": {},
  "uncertainty": {}
}
```

El ID es técnico y temporal. La posición en un mapa de suelo y su incertidumbre son
más importantes que mantener una etiqueta visual arbitraria en pantalla.

## 9. Presentación y exportación

El producto histórico proponía PDF y exportación para software estadístico. Se conserva
la intención, con estas reglas:

- Un PDF facilita lectura y trazabilidad, pero no garantiza veracidad por sí mismo.
- Exportar datos estructurados además del informe: JSON, CSV y GeoJSON cuando aplique.
- Incluir versión del modelo, configuración, unidades, calidad y advertencias.
- Diferenciar observación, estimación y corrección manual.
- Conservar evidencia suficiente para auditoría sin almacenar video innecesario.

## 10. Prioridades resultantes

### Ahora

1. Cambiar el experimento de “maceta completa” a “tejido vegetal del plantín”.
2. Crear un proyecto de etiquetado separado para no contaminar clases.
3. Entrenar un detector/segmentador de plantines con negativos difíciles.
4. Evaluar estabilidad de detección antes de ajustar nuevamente los IDs.
5. Definir un surco o región válida en cámara.

### Después de disponer de imágenes reales de cultivo

1. Módulos por cultivo y etapa fenológica.
2. Detección de hileras y selección de bloques.
3. Conteo único en mapa de suelo.
4. Espaciamiento, CV, vacíos y plantas dobles.
5. Variabilidad de tamaño, forma y color con validación agronómica.
6. Informes, exportación y sincronización web opcional.

### No afirmar todavía

- Precisión agronómica o poblacional validada.
- Identidad biológica persistente de cada planta.
- Distancias centimétricas usando solo GPS de teléfono.
- Diagnóstico nutricional o sanitario a partir del verde.
- Operación confiable a 15-20 km/h con un celular sostenido a mano.

## 11. Criterio rector

PlantCensus no debe limitarse a “encontrar verde”. Debe identificar **qué planta es**, en
**qué surco está**, **si ya fue contada**, **qué separación tiene** y **con qué nivel de
incertidumbre** se obtuvo el resultado.

La primera prueba puede usar plantines de acelga, pero cada decisión de datos,
seguimiento y medición debe acercar el sistema a cultivos extensivos y no a reconocer
el recipiente del experimento.

## 12. Ideas recuperadas del ensayo forestal

El documento forestal revisa visualmente fallas de una prueba anterior. Sus comentarios
no se adoptan como requisitos; aportan patrones de error y preguntas de producto que
siguen siendo útiles.

### 12.1 El surco funciona como contexto, no como clase visual

Se propone excluir plantas que estén fuera de las zonas de surco y construir una
“máscara” aprovechando la uniformidad del suelo. La idea transferible es correcta: la
búsqueda debe restringirse a una región agrícola válida.

La implementación moderna no debe asumir que el suelo es uniforme. Rastrojo, humedad,
huellas y sombras rompen esa condición. PlantCensus debería combinar:

- detección automática de ejes o bandas de surco;
- selección/corrección manual cuando exista ambigüedad;
- seguimiento temporal de esas bandas;
- exclusión explícita de detecciones pertenecientes a surcos vecinos.

### 12.2 Negativos difíciles y filtros de plausibilidad

La prueba seleccionaba zonas oscuras, blancos intensos y regiones grandes de malezas.
Esto anticipa tres familias de negativos que deben formar parte del dataset:

- sombras, huecos y objetos oscuros;
- reflejos, suelo sobreexpuesto y residuos claros;
- malezas o coberturas vegetales extensas.

Brillo, color y tamaño sirven como señales auxiliares, no como reglas absolutas. Una
planta válida puede estar sombreada, ser clara o crecer más de lo esperado. El modelo
debe aprender la forma y el contexto; los filtros rígidos solo eliminan casos físicamente
imposibles o claramente fuera del área de trabajo.

### 12.3 Maleza no equivale a “región verde grande”

El documento relaciona selecciones muy grandes con malezas. Eso puede ser una buena
hipótesis inicial, pero no una definición. Cultivos solapados, plantas múltiples o una
etapa avanzada también pueden formar regiones grandes. Conviene modelar por separado:

- instancia de planta del cultivo;
- maleza de hoja ancha;
- maleza gramínea;
- vegetación agrupada no separable;
- detección incierta.

### 12.4 Tonalidad relativa

Se propone resumir las clases predominantes de verde entre plantas previamente
seleccionadas. La secuencia correcta es importante: primero identificar la planta
correcta y luego analizar su color. El suelo, la maleza y las sombras no deben entrar
en el cálculo foliar.

Para comparar tonalidad será necesario registrar iluminación, exposición y balance de
blancos, o utilizar una referencia de color. Sin calibración, informar diferencias
relativas dentro de una captura, no diagnósticos absolutos.

### 12.5 Orientación y detalle

El material propone orientación vertical para observar un único surco con mayor detalle
y conservar resolución sobre plantas lejanas. La idea útil no es imponer “retrato” en
todos los casos, sino hacer coincidir el eje largo de captura con el surco y priorizar
detalle por planta sobre cantidad de surcos simultáneos.

La app puede ofrecer un modo inicial “un surco” como configuración de mayor precisión.
Modos multisurco deberán habilitarse solamente cuando resolución y modelo alcancen una
calidad validada.

### 12.6 La medición por fotograma es inestable

El documento muestra dos fotogramas consecutivos de una misma escena con mediciones que
cambian aproximadamente:

- 27 cm a 40 cm;
- 54 cm a 81 cm;
- 23 cm a 29 cm.

La geometría física no cambió; cambió la proyección y/o la detección. Esta evidencia
descarta usar distancias instantáneas entre centros de cajas como resultado agronómico.

La medición futura debe:

1. localizar el punto de contacto de cada planta con el suelo;
2. estimar plano, perspectiva y pose de cámara;
3. proyectar observaciones a coordenadas persistentes del surco;
4. fusionar múltiples fotogramas con incertidumbre;
5. medir entre identidades estabilizadas, no entre cajas instantáneas;
6. invalidar el resultado cuando la geometría no sea observable.

### 12.7 Consecuencia para el próximo modelo

El siguiente experimento debe evaluar por separado:

- detección de tejido vegetal;
- clasificación de planta correcta frente a maleza;
- pertenencia al surco;
- estabilidad de la misma instancia en video;
- error de ubicación del punto de suelo;
- error de distancia después de estabilización.

Una buena métrica de cajas en fotografías aisladas no demuestra que el sistema pueda
contar o medir correctamente durante un recorrido.

## 13. Precisiones recuperadas de las figuras originales

La edición original de 17 páginas contiene el mismo núcleo conceptual que la copia ya
analizada, pero sus figuras permiten precisar varias ideas positivas.

### 13.1 Zonas de análisis con distinto propósito

Las ilustraciones separan visualmente una franja longitudinal principal y sectores
laterales o transversales. PlantCensus puede convertir esa idea en tres zonas explícitas:

- **zona núcleo**: plantas válidas para conteo y espaciamiento;
- **zona de transición**: observaciones conservadas para continuidad, pero todavía no
  agregadas al resultado;
- **zona excluida**: otros surcos, cabeceras o áreas fuera del muestreo.

Esta transición evita que una planta aparezca o desaparezca del conteo por una pequeña
oscilación de cámara cerca del borde. La pertenencia debe estabilizarse durante varios
fotogramas y conservar el motivo de inclusión o exclusión.

### 13.2 Corredor de medición estrecho

La figura de espaciamiento muestra un eje central y límites laterales que convergen con
la perspectiva. Esto refuerza que el conteo puede tolerar una región más amplia, pero la
medición necesita un corredor más estricto alrededor del eje del surco.

La anchura del corredor debe expresarse en coordenadas del suelo, no como una franja de
píxeles constante. Las plantas alejadas ocupan menos imagen y los límites aparentes
convergen hacia el horizonte.

### 13.3 Longitud observada como denominador

Una suma de plantas aislada no describe implantación. Cada resultado debe estar ligado
a longitud de surco válida, superficie observada o cantidad de muestras aceptadas. Los
tramos descartados por movimiento, desenfoque u oclusión no pueden contarse como área
relevada.

Resultados recomendados:

- plantas por metro de surco;
- longitud válida y longitud descartada;
- porcentaje de cobertura evaluable;
- número de observaciones por planta;
- confianza e incertidumbre del tramo.

### 13.4 Desarrollo relativo a vecinos comparables

Las imágenes comparan plantas de dos surcos y señalan retraso, adelanto y desplazamiento
lateral. La comparación debe realizarse contra una línea base local: mismo cultivo,
variedad, etapa, lote, surco cercano y condiciones de captura similares.

El tamaño aparente en píxeles no equivale a desarrollo. Primero debe corregirse escala y
perspectiva; después pueden calcularse percentiles o desvíos relativos. La app debe
reportar “atípica respecto del tramo” antes que asignar una causa agronómica.

### 13.5 Plantas dobles como problema de instancia

La figura muestra hojas próximas que pueden tocarse o superponerse. Para resolverlo, el
dataset debe contener anotaciones explícitas de cada planta visible aun cuando sus hojas
se solapen. También conviene registrar una categoría `cluster_uncertain` cuando la
imagen no permita determinar cuántas emergencias existen.

El sistema no debe forzar un número exacto cuando la evidencia visual es insuficiente;
puede guardar un intervalo o solicitar revisión.

### 13.6 Muestreo planificado y comparable

La selección previa de sectores de un lote puede convertirse en un plan de muestreo:

- cantidad objetivo de recorridos;
- ubicación o sector sugerido;
- longitud mínima por muestra;
- repetición temporal en puntos comparables;
- estado completo, incompleto o inválido.

Esto aporta más valor que guardar videos aislados, porque permite comparar campañas,
fechas, tratamientos y zonas sin confundir cambios del cultivo con cambios del método de
captura.
