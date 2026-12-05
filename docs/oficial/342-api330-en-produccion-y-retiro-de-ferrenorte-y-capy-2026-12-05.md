# API 330 en producción y retiro de Ferrenorte y Capy Battle

5 de diciembre de 2026, en el servidor Ubuntu `conectate`, con acceso por Tailscale SSH como
`alvaro`.

## API 330

La corrección del [informe 341](341-envio-en-chats-heredados-2026-12-05.md) está activa:
`novvin-api-330-b9de3d5da640`, commit `e7399c4d`.

- **Rollout:** `~/.local/state/novvin-rollouts/330-fX48Fcn`, siguiendo el procedimiento de la
  329.
  - Se usaron los 555 archivos de `infrastructure/local-fallback/api`, idénticos a los blobs de
    Git y exportados sin conversión de finales de línea.
  - `fuentes.sha256` tiene la huella `2bc789ed…`.
  - Dentro de la imagen `sha256:b9de3d5d…` se comprobaron los 275 archivos de `src` y
    `scripts`.
- **Ensayo (`activar.py --solo-previo`):** el override solo cambia la imagen, el contexto y la
  marca de versión de la API. El resto de la configuración de la API y los otros 11 servicios no
  cambian.
- **Activación:**
  - se esperó una ventana sin llamadas, salas ni directos;
  - antes se guardó el override en `rollback/`;
  - solo se recreó `api`, que quedó sana en **33,5 s** con las 25 capacidades y el commit
    esperado;
  - ningún otro servicio se recreó;
  - el script vuelve solo a la 329 si falla cualquier comprobación (no hizo falta).
- **Prueba pública de producción, de solo lectura:** **53 de 53** con `NOVVIN_EXPECT_RELEASE=novvin-api-330`, antes y después del
  retiro.

## Retiro de Ferrenorte y Capy Battle

El propietario eligió borrar Ferrenorte y Capy Battle, con copia final. Elara, los experimentos
del plan 105 y `conectate-live` se conservan como estaban, por decisión suya.

- **Copia final**, verificada con `gzip -t` y con `SHA256SUMS`, en
  `/mnt/conectate-backup/retiro-ferrenorte-capy-2026-12-05/`:
  - los volúmenes `ferrenorte-test-db` (1336 entradas) y `ferrenorte-test-uploads`;
  - la carpeta `~/ferrenorte-test`, que incluía un `server.env` con credenciales;
  - `~/novvin-capy-releases`, con los scripts y paquetes de despliegue;
  - la lista de imágenes retiradas.
- **Borrado:**
  - contenedores `ferrenorte-test-app-1` y `ferrenorte-test-database-1`;
  - volúmenes `ferrenorte-test-db` y `ferrenorte-test-uploads`;
  - imágenes `ferrenorte-test-app:latest` y `ferrenorte-dev-shell:20261021`;
  - las 12 imágenes `capy-*` y `novvin-api:capy-*`;
  - las carpetas `~/ferrenorte-test` y `~/novvin-capy-releases`.
  - Las imágenes de Capy compartían capas con las de Novvin, así que el espacio liberado es
    pequeño.
- **Comprobación:** ya no quedan contenedores, imágenes, volúmenes ni carpetas de Ferrenorte o
  Capy en la cuenta `alvaro`. Siguen en marcha Novvin y LeeContigo (`leecontigo-web-beta`,
  `leecontigo-cuentas-beta`, `leecontigo-tailscale` y `leecontigo-vercel-bridge`).

## Pendiente que requiere al propietario (sudo)

`ferrenorte-sshd.service` sigue **activo** y habilitado: es un segundo servidor SSH
(`/etc/systemd/system/ferrenorte-sshd.service`). También quedan `/opt/ferrenorte-dev` y
`/opt/ferrenorte-dev-shell`, propiedad de root. Para retirarlos:

```bash
sudo systemctl disable --now ferrenorte-sshd.service
sudo rm /etc/systemd/system/ferrenorte-sshd.service
sudo systemctl daemon-reload
sudo rm -rf /opt/ferrenorte-dev /opt/ferrenorte-dev-shell
```

## Hallazgo de seguridad

`docker-compose.override.yml` (modo 600) contiene en texto plano la cadena de conexión de la API
a PostgreSQL, con contraseña. Conviene llevarla a un archivo de secretos de Compose montado
solo en `api`, igual que el de Redis de la señalización, y rotar la contraseña.
