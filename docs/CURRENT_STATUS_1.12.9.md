# PlantCensus 1.12.9 - Corredor cerrado y panel compacto

Fecha: **26 de agosto de 2026**.

## Cambios

- El corredor ocupa el 72 % central de la cámara: `x = 0.14` a `x = 0.86`.
- El área válida queda cerrada visualmente por los cuatro lados.
- El límite superior comienza debajo de los controles de estado y medición.
- El límite inferior coincide con el espacio anterior al panel de análisis.
- El filtro previo al tracker comprueba `x` e `y`; una planta detrás de la interfaz
  no recibe ID y no aumenta `Visibles` ni `Únicas`.
- El panel inferior se redujo de 225 a 145 dp y conserva todas las acciones y
  métricas principales.

## Prueba prioritaria

Confirmar en el teléfono que las líneas coinciden con el área que realmente cuenta.
Probar plantas próximas a cada uno de los cuatro bordes y verificar que el contador
solo cambia después de que el centro de la detección ingresa al rectángulo.

Este corredor sigue siendo fijo y experimental. El próximo ajuste se decidirá con
capturas reales antes de incorporar ancho regulable o perspectiva trapezoidal.
