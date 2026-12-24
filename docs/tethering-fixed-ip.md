# IP fija en Tethering Nativo: qué es posible y qué no

Este documento responde a dos preguntas concretas:

1. ¿Se puede **fijar** la IP/subred del punto de acceso (tethering nativo) para que los clientes
   siempre vean la misma dirección?
2. ¿Fijar esa IP sirve para **ofuscar el consumo** frente a planes que limitan o prohíben el
   tethering?

---

## 1. La subred del hotspot la elige el sistema, no la app

Desde Android 7 el direccionamiento del tethering vive en el módulo `Tethering`
(APEX `com.android.tethering`, antes `frameworks/base/services/.../tethering`), no en el APK del
fabricante ni en la app que llama a `startLocalOnlyHotspot()`.

Evidencia en AOSP (`packages/modules/Connectivity`):

- `TetheringConfiguration.LEGACY_DHCP_DEFAULT_RANGE` define el rango heredado
  `192.168.42.2 … 192.168.49.254`, es decir el sistema baraja **ocho** subredes `/24`
  (`192.168.42.1` … `192.168.49.1`) y no una fija.
- `PrivateAddressCoordinator.requestDownstreamAddress(...)` es quien entrega la dirección al
  servidor DHCP del hotspot:

  ```java
  final LinkAddress cachedAddress = mCachedAddresses.get(addrKey);
  if (useLastAddress && cachedAddress != null
          && !isConflictWithUpstream(asIpPrefix(cachedAddress))) {
      mDownstreams.add(ipServer);
      return cachedAddress;   // reutiliza la última dirección…
  }
  final int prefixIndex = getStartedPrefixIndex();   // …o elige un prefijo aleatorio
  ```

  `getStartedPrefixIndex()` selecciona el bloque base entre `192.168.0.0/16` (~0,4 % de las veces),
  `172.16.0.0/12` (~5,9 %) y `10.0.0.0/8` (~93,7 %). Además el coordinador **evita** prefijos que
  se solapen con la red del upstream (la Wi-Fi a la que está conectado el móvil) y con otros
  downstreams activos.
- El "reuse last address" explica la observación empírica de que a veces la IP *parece* fija: si no
  hay conflicto con el upstream, el sistema devuelve la misma dirección que la vez anterior. En
  cuanto el móvil cambia de red Wi-Fi de origen, o hay un downstream con ese prefijo, la dirección
  cambia. No es un contrato: es un acierto probabilístico.

### Qué NO expone la API pública

- `WifiManager.startLocalOnlyHotspot()` y `SoftApConfiguration` sólo permiten SSID, passphrase,
  banda/canal, seguridad, SSID oculto y MAC. **No** hay campos de IP, máscara, rango DHCP ni
  gateway (comprobado en la referencia de `SoftApConfiguration`: `getBands`, `getChannels`,
  `getSsid`, `getPassphrase`, `getSecurityType`, `getBssid`, `isHiddenSsid`).
- `TetheringManager.startTethering()` no recibe parámetros de direccionamiento.
- En modo *Zona Wi-Fi nativa* el estado del hotspot ni siquiera es propiedad de la app: lo controla
  Ajustes, así que DirectRouter no puede "reconfigurarlo" después.

### Lo que sí existe (requiere root o el fabricante)

| Ruta | Qué permite | Coste |
|---|---|---|
| Overlay de recursos del OEM (`config_tether_dhcp_range`, `config_p2p_leases_subnet_prefix_length`) | Fijar el rango de una build del sistema | Sólo para el fabricante / build propia |
| `cmd tethering` / `service call` con UID de sistema | Forzar parámetros del módulo | Root/system |
| Editar `dnsmasq`/`dhcpd` del APEX y reiniciar el módulo | Rango DHCP propio | Root + reescritura tras cada actualización de APEX |
| Hotspot de terceros con root (p. ej. script propio con `hostapd` + `dnsmasq`) | Control total de subred | Root, pierde el upstream automático del sistema |

Sin root, ninguna de estas rutas está disponible: la app sólo puede **leer** la IP resultante
(que ya hace `NetworkInterfaceScanner`) y **adaptarse**.

### Mitigación implementada: dejar de necesitar una IP fija

Como la IP del host es impredecible pero **siempre es el gateway de la red del cliente**,
`RouterEndpointDiscovery` resuelve el endpoint en el momento de conectar:

1. Si `LinkProperties` del cliente expone la ruta por defecto, usa ese gateway.
2. Si no (típico en Wi-Fi Direct y en algunos OEM), deriva el candidato de la propia IP y el
   prefijo (`x.y.z.1` para `/24–/30`, `x.y.1.1` para `/16–/23`), verifica que pertenezca al mismo
   CIDR y que no coincida con la propia IP, y no devuelve candidato si queda fuera de la subred o
   para prefijos fuera de `/16–/30` (incluidos `/31` y `/32`).
3. Si no, prueba la IP recordada y los valores por defecto documentados
   (`192.168.49.1`, `192.168.43.1`, `192.168.42.1`).
4. Valida cada candidato con un TCP connect al puerto del proxy y **guarda** el que responde.

Resultado: el cliente sigue funcionando cuando el hotspot pasa de `192.168.43.1` a `192.168.97.1`,
sin intervención manual y sin tocar el sistema.

---

## 2. Fijar la IP no ofusca el consumo

Conviene distinguir dos mecanismos independientes:

**a) El marcado de "esto es tethering" no depende de la IP.** El host reenvía paquetes entre `ap0`
y `rmnet` con reglas de enrutamiento/BPF del módulo `Tethering`; el operador no ve el
`192.168.x.1` del hotspot, ve el NAT del móvil. Las señales típicas de detección son el **salto de
TTL** de los paquetes reenviados, el **User-Agent** y otras huellas DPI, y el patrón de conexiones
(un solo IMEI con muchas sesiones simultáneas). Cambiar la subred privada no altera ninguna de
ellas: el tráfico sigue saliendo por el mismo `rmnet0` y se contabiliza igual.

**b) Lo que sí cambia la huella es terminar el tráfico en la app.** Cuando el cliente usa el proxy
(HTTP/`CONNECT`, SOCKS4/5) o el Cliente VPN, los paquetes que salen del móvil **no son reenviados**
por el kernel: los origina un socket del propio proceso DirectRouter. Eso elimina el salto de TTL,
porque el paquete nace con el TTL del teléfono y no arrastra el del cliente. Es la palanca técnica
real para que el tráfico se parezca al de una app del propio móvil, y la app ya la ofrece.

Limitaciones técnicas a considerar:

- `CONNECT` (HTTPS) es opaco para el operador, pero HTTP en claro, SNI, DNS y el fingerprint TLS
  siguen siendo visibles; el proxy no los disfraza.
- Ninguna de estas técnicas está garantizada y muchas chocan con los **términos de servicio** del
  operador (limitación de velocidad, bloqueo o facturación del tethering). Este repositorio
  documenta el comportamiento técnico; la decisión de uso es del usuario.
- Si se busca anonimato del cliente frente a la red, el cliente VPN ya resuelve el reparto de DNS
  (`mapdns`) y las rutas; no hace falta IP fija para eso.

---

## 3. Optimizaciones de rendimiento, estabilidad y privacidad

Sin root no es posible modificar cómo el kernel o el operador gestionan el NAT móvil, pero sí optimizar el comportamiento propio del proxy y evitar fugas innecesarias:

**Rendimiento**

- **Buffers de socket dimensionados antes del `connect()`** (`ProxySocketTuning`, 256 KB por
  sentido). El valor por defecto de Android (~64 KB) limita un solo flujo TCP a
  `64 KB / RTT`: en un enlace móvil de 50 ms son ~10 Mbit/s aunque la radio dé mucho más, y en un
  relay se paga dos veces (cliente↔proxy y proxy↔origen). Se aplica tanto al socket aceptado como
  al saliente, y la configuración es *best-effort* para mantener compatibilidad con ROMs restrictivas.
- **`TCP_NODELAY` + keep-alive** en ambos extremos, evitando retrasos del algoritmo de Nagle en
  tráfico interactivo.

**Estabilidad**

- **Reenlace automático del proxy** cuando Android rota la subred del hotspot con el tethering
  activo (`HostRouterService.rebindProxyTo`). En modo `AUTO_LOCAL`, el servicio abre el nuevo
  listener en el mismo puerto y sólo después cierra el anterior, conservando el contador de tráfico
  y el estado. Si el puerto no puede tomarse en la nueva dirección, se mantiene el listener anterior
  para no interrumpir el servicio.

**Privacidad en cabeceras y origen de tráfico**

- **Eliminación de cabeceras de identidad del cliente** al reenviar HTTP:
  `X-Forwarded-For`, `X-Forwarded-Host`, `X-Forwarded-Proto`, `X-Real-IP`, `Forwarded`, `Via`,
  `Client-IP`, `X-Client-IP`, `True-Client-IP`, `CF-Connecting-IP`. Esto evita exponer la IP
  privada del cliente o cadenas de proxy en peticiones salientes.
- Con el Cliente VPN o el proxy, el paquete lo origina un socket del propio proceso DirectRouter,
  por lo que **el TTL de salida es el del teléfono** y no arrastra el del cliente, a diferencia del
  reenvío directo por kernel del tethering.
- Límites técnicos: aunque `CONNECT` cifra el flujo HTTPS, el SNI, el fingerprint TLS, el DNS y el
  tráfico HTTP sin cifrar siguen siendo observables. Ninguna de estas medidas garantiza evadir
  políticas de operador; ver §2 y los términos de servicio.

---

## 4. Alternativas cuando se requiere una IP fija estricta

Camino recomendado si el objetivo es reproducibilidad de configuración (no ofuscación):

1. **Documentar la IP de cada sesión** — comportamiento ya integrado: la UI del host muestra IP, interfaz y URL PAC;
   el cliente la autodescubre.
2. **Fijarla en el cliente, no en el host** — `BindMode.SPECIFIC_IP` ya permite anclar el proxy del
   host a una IP concreta *si esa IP está activa*; en tethering nativo no se puede forzar que el
   sistema la elija, sólo verificar y fallar con un mensaje claro (que es lo que hace hoy).
3. **Hotspot propio con root** — la única vía para fijar subred/DHCP sin depender del OEM.
   Queda fuera del alcance de una app sin root, que es la promesa del proyecto.

---

## 5. Consideraciones sobre Android 17 (API 37)

El proyecto mantiene `targetSdk` en **36** (Android 16). Una futura migración a `targetSdk` 37
implicará declarar y solicitar en tiempo de ejecución el permiso `ACCESS_LOCAL_NETWORK` (grupo
`NEARBY_DEVICES`) para aceptar conexiones entrantes de la red local, así como gestionar su
denegación antes de enlazar el socket de escucha del proxy.
