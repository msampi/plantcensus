# Publicación de PlantCensus en Google Play

## Identidad de la aplicación

- Nombre: `PlantCensus`
- Paquete inmutable: `com.sowmetry.app`
- Versión preparada: `1.22.0` (`versionCode 57`)
- API objetivo: Android 16 / API 36
- Artefacto: `PlantCensus-1.22.0-play.aab`

## Firma

La clave privada de carga y sus credenciales están fuera de Git:

- `~/.config/sowmetry/sowmetry-upload.jks`
- `~/.config/sowmetry/keystore.properties`

Ambos archivos necesitan una copia de seguridad cifrada. No deben enviarse por
correo, chat ni incorporarse al repositorio.

Certificado público de la clave de carga:

- SHA-1: `92:10:DE:76:87:3A:BD:B5:AA:90:75:D0:1D:38:B4:1A:9A:59:86:D2`
- SHA-256: `25:D0:9A:F3:D8:46:D1:15:36:D8:B7:CB:54:AA:CD:3E:91:F4:04:0E:78:B1:93:96:82:62:55:E4:67:BE:85:4C`

Esta es la firma de **carga**, no la firma con la que Google Play instalará la
aplicación. Después de subir el primer AAB, copiar desde Play Console el SHA-1
de **Play App Signing** y añadirlo al cliente OAuth Android de Google Cloud. Si
se omite, el ingreso con Google fallará en instalaciones de Play Store.

## Formularios de Play Console

- Política de privacidad: `https://sowmetry.ironmesh.com.ar/privacidad`
- Eliminación de cuenta: `https://sowmetry.ironmesh.com.ar/eliminar-cuenta`
- Sitio: `https://sowmetry.ironmesh.com.ar`
- Soporte: `sowmetry@gmail.com`

La app usa cámara, ubicación mientras está en uso, Internet y datos básicos de
Google. No solicita ubicación en segundo plano. Declarar los datos sincronizados
de cuenta, dispositivo, lotes, recorridos y ubicación con precisión.

## Secuencia segura

1. Subir el AAB a Prueba interna.
2. Activar Play App Signing.
3. Registrar su SHA-1 en Google Cloud.
4. Instalar desde Play Store y validar Google, cámara, GPS, ONNX y sincronización.
5. Ejecutar la prueba cerrada requerida por el tipo de cuenta.
6. Completar ficha, seguridad de datos, clasificación y acceso para revisión.
7. Solicitar producción únicamente después de validar eliminación de cuenta.
