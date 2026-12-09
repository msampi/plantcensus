# PlantCensus 1.12.7 - Inicio manual y corredor de conteo

Fecha: **26 de agosto de 2026**.

## Objetivo de esta prueba

Dar al operador tiempo para alinear la cámara con el surco correcto y evitar que
plantas visibles de hileras vecinas generen IDs antes de poder corregir el encuadre.

## Cambios implementados

- La cámara abre en estado `PREPARACIÓN` y no ejecuta inferencia automáticamente.
- El botón inicial dice `INICIAR RECORRIDO`.
- Al volver desde segundo plano, el recorrido queda pausado y requiere continuación
  explícita.
- Dos líneas delimitan un corredor central y las bandas laterales se oscurecen sin
  ocultar el contexto.
- Solo pasan al tracker detecciones con centro horizontal normalizado entre `0.22`
  y `0.78`.
- Las detecciones laterales no reciben ID, no se cuentan y no se guardan como muestra
  ni evidencia.
- Pausar, continuar, finalizar y descartar conservan sus significados anteriores.

## Alcance experimental

El corredor es fijo y rectangular. No detecta automáticamente las hileras, no sigue
su perspectiva y todavía no permite ajustar el ancho. El modelo procesa el fotograma
completo; la exclusión ocurre después de la inferencia y antes del tracking.

## Prueba recomendada

1. Abrir un recorrido con dos o más surcos visibles.
2. Confirmar que no aparecen cajas ni aumenta el contador durante la preparación.
3. Alinear un único surco dentro del corredor y pulsar `INICIAR RECORRIDO`.
4. Mantener plantas de otro surco en una banda lateral y comprobar que no reciben ID.
5. Desplazar lentamente una planta lateral hacia el corredor y observar el margen de
   reacción disponible.
6. Pausar y continuar, verificando que el contador no cambie durante la pausa.
7. Enviar una captura o diagnóstico para ajustar el ancho y decidir si el siguiente
   corredor debe ser regulable o trapezoidal.
