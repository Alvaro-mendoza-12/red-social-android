# Destino de los anuncios validado en la app

5 de diciembre de 2026. La revisión móvil integral sigue abierta.

## Defecto

Al crear un anuncio en Social con la opción «Sitio web», el destino quedaba como `https://` a
secas. La app solo comprobaba `startsWith("https://")`, así que permitía continuar y publicar.

El servidor rechaza ese destino (`PROMOTION_DESTINATION_INVALID` en `social-promotions.js`),
pero el rechazo llegaba después de subir las imágenes de todas las tarjetas, y el usuario veía
un «No se pudo publicar» genérico.

## Corrección

`isPromotionDestinationValid` en `SocialPromotionManager.kt` replica la regla del servidor. Se
acepta:

- una de las secciones de la app;
- o un enlace `https` a un dominio público, con punto en el nombre, sin credenciales, sin
  puerto, sin direcciones locales y de 2000 caracteres como máximo.

Los botones «Continuar» y «Publicar anuncio» no se activan hasta que todas las tarjetas tienen
un destino válido.

## Pruebas

- `PromotionDestinationTest`, con 2 casos:
  - se aceptan las secciones de la app y un enlace público;
  - se rechazan `https://`, `http`, `localhost`, una IP privada, credenciales, un puerto, un
    nombre sin dominio y `javascript:`.
- `presentation.social` completo: **155 pruebas, 0 fallos**.

## Revisado sin defectos

`CommunityMusicLibraryViewModel` y `MomentViewingTools`.

## Pendiente

Irá en la siguiente candidata. La 208 no lo contiene.
