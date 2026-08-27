# Sowmetry

Aplicación móvil y plataforma de visión artificial para recorridos agrícolas,
conteo experimental de plantas, georreferenciación e historial de campo.

> Repositorio privado y software propietario. Los resultados de los modelos
> actuales son experimentales y no deben utilizarse como única base para
> decisiones agronómicas.

## Empezar por la documentación

- [Contexto canónico para IA](docs/AI_SYSTEM_CONTEXT.md)
- [Guía humana del código](docs/CODE_GUIDE.md)
- [Índice de documentación](docs/README.md)
- [Licencias de terceros](docs/THIRD_PARTY_LICENSES.md)

## Componentes versionados

```text
src/             Preparación, entrenamiento y exportación
mobile/android/  Aplicación Android
docs/            Documentación
```

Los modelos ONNX necesarios para compilar Android se conservan en
`mobile/android/app/src/main/assets/`.

## Material no versionado

Por privacidad, licencia y tamaño, Git no incluye:

- datasets, imágenes y videos de campo;
- proyectos y bases de Label Studio;
- checkpoints y resultados completos de entrenamiento;
- APK y otros binarios de publicación;
- entornos virtuales, cachés y credenciales.

Estos elementos se administran fuera del repositorio y deben conservar su
trazabilidad de origen, licencia, sesión de captura y versión.

## Aplicación Android

```bash
cd mobile/android
./gradlew assembleDebug
```

La versión canónica está definida en `mobile/android/app/build.gradle`.

## Estado

Sowmetry continúa en etapa experimental. El funcionamiento offline es un
requisito central. La sincronización con la plataforma web se implementará
mediante una API versionada y una cola local idempotente.

## Plataforma web

La web, autenticación, API y PostgreSQL se desarrollan por separado en el
repositorio privado `https://github.com/sowmetry-dev/sowmetry-web`.

