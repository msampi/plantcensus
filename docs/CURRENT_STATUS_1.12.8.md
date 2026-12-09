# PlantCensus 1.12.8 - Corredor de conteo ampliado

Fecha: **26 de agosto de 2026**.

Esta versión conserva el inicio manual incorporado en 1.12.7 y amplía el corredor
central del 56 % al 64 % del ancho de cámara. El rango válido es `x = 0.18` a
`x = 0.82`; cada lateral mantiene un 18 % visible pero excluido del tracking y del
conteo.

El cambio busca tolerar mejor las oscilaciones normales de una cámara sostenida a
mano sin perder la anticipación visual de plantas pertenecientes a hileras vecinas.
El corredor continúa siendo fijo y rectangular hasta disponer de una prueba real.
