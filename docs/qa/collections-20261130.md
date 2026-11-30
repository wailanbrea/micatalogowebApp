# Cobros: `Failed requirement` después de un abono

## Reporte y alcance

El usuario reporta que Android abre Cobros, pero al registrar muestra `Failed requirement`.
La captura del resumen muestra RD$1,900 por cobrar y un cliente pendiente.
No se consultó ni modificó la cuenta comercial para reproducirlo; los importes
de abono previo usados abajo son sintéticos, no datos confirmados del cliente.

Baseline Android: `d44c03f`. No se modificaron versiones, contratos API, UUID,
outboxes, esquema Room ni backend.

## Causa reproducida

`PaymentDao.insertWithAllocations` validaba el nuevo importe contra
`sale.pendingAmount - allocatedAmount(...)`. El saldo pendiente ya incorpora
los abonos aplicados por `RecordPaymentUseCase`; la validación los descontaba
por segunda vez.

Ejemplo sintético: factura3250, pagado1350, pendiente1900. La validación anterior
limitaba el siguiente abono a550 y rechazaba tanto1000 como1900 con
`IllegalArgumentException: Failed requirement.`

Se valida ahora contra el pendiente actual y, de forma independiente, contra
el total menos asignaciones históricas. Se mantienen tienda, cliente,
factura vigente, importes positivos y límites de sobrepago. Las validaciones
de cliente y factura informan mensajes accionables en lugar de errores genéricos.

## Evidencia ejecutada

- RED: `PaymentAllocationValidationTest`, tres casos, dos fallidos reproduciendo
  el error en el método real del DAO (queries sustituidas por datos sintéticos,
  sin SQLite, red ni dispositivo).
- GREEN: cinco casos JVM, todos aprobados. Incluyen cobro restante1900,
  otro abono1000, rechazo de sobrepago, cliente equivocado, factura anulada,
  proyección pendiente obsoleta y asignaciones locales incompletas.
- Suite JVM completa:181 pruebas,0 fallos,0 errores,0 omitidas.
- `assembleDebug` y `assembleDebugAndroidTest`: compilación correcta con
  `.offlinecheck.syncqa`, API `http://127.0.0.1:18767/`, perfil `all`.
- Regresión Room añadida: dos abonos40+60 liquidan100, un tercero se rechaza.
  **Compilada, no ejecutada**.

Comando:

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug assembleDebugAndroidTest `
  -PmiCatalogoOfflineCheck=true -PmiCatalogoQaProfile=all `
  -PmiCatalogoApiBaseUrl=http://127.0.0.1:18767/ --console=plain
```

## Límite y siguiente verificación

El AVD Pixel_9a no arrancó: el emulador informa falta de aceleración hardware
y conflicto con Hyper-V. No se modificó la configuración del equipo para evitarlo.
El único ADB disponible inicialmente era un teléfono físico; no se instaló ni
ejecutó instrumentación allí. Pendiente ejecutar Room/UI en un emulador operativo
y confirmar el caso concreto del cliente después de una actualización autorizada.
En esa primera verificación no se publicó APK ni se registró ningún cobro real.

## Publicación autorizada posteriormente

El usuario autorizó publicar y sustituir la APK anterior. Se publicó1.0.140,
código141, paquete `com.bsolutions.micatalogo`, release no debuggable con
el certificado existente. El helper de firma volvió a ejecutar las pruebas JVM
y compiló la release correctamente.

- URL: `https://micatalogo.bsolutions.dev/downloads/bspos-1.0.140-release.apk`
- SHA256: `12f7cd698361b7c6543c8075e4b2003757fee9eb148edbf61741b0738e8d7447`
- Tamaño:84101952 bytes.
- APK descargada públicamente y verificada de nuevo: paquete, versión, firma,
  SHA y tamaño coincidentes.
- La APK anterior1.0.139 ya estaba ausente antes de este despliegue (HTTP404
  y carpeta pública sin APKs). Al finalizar sólo está publicada la nueva.
- Manifiesto anterior respaldado y comprobado en almacenamiento privado del VPS.
- Usuarios14 y tiendas12, con hashes de IDs idénticos antes y después.
- Sin migraciones, seeders, cambios de datos ni instalación en teléfono físico.
- La prueba Room/UI continúa pendiente por el problema de aceleración descrito.
