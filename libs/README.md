# Private compile-only SDK

`MultiRegionDX-API-1.5.jar` is the owner-supplied private API 1.5 compile dependency.
SHA-256 `425aaaecc6bb8c2e1f7647f96372dd01bb4fa21a7c38f996c8349915825e749f`.

`MultiRegionDX-API-1.0.5-beta.5.jar` supplies legacy API 1.2 linkage tests.
SHA-256 `6d148bfefa34f6eb82c412d023ecb0ea4914c887d14929da162ad9951bf4b72d`.

Development/test classpath only. Never shade, relocate, distribute as a public
SDK, or put this file in a Minecraft plugins folder. Runtime definitions come
from the installed MultiRegionDX plugin. No `Default*` implementation is used.
