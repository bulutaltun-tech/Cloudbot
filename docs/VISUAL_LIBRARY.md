# Local visual reference library — Build 14

Settings > Görsel kütüphane maps the existing catalog's topics and product/machine states
to optional references. The library counter counts actual local PNG files, not catalog entries.

1. Take your own permitted screenshot or choose an already cropped reference.
2. Open Ayarlar > Görsel kütüphane, choose a module/topic or product/machine state,
   and choose Görsel ekle / Görseli değiştir.
3. Drag a rectangle around the object in the downsampled preview. Save only a valid patch:
   at least 16 × 16, each edge at most 1024 pixels, total area at most 256,000 pixels.
4. The crop is decoded from the original screenshot dimensions. The preview and source
   are not stored by CloudBot. Full screenshots are limited to 24 MiB / 16 million pixels.
   A small pre-cropped image may be saved whole.
5. Confirm, select for manual testing, and test on the target screen. Keep reference
   variants such as before/after distinct. Delete or replace an inaccurate reference.

Stored PNGs are in private no-backup app storage, keyed by the same SHA-256 topic identity.
An optional screenshot dimension hint is saved separately, not the URI or source image.
The PNG write is atomic. Existing Build 13 references remain compatible.
An 8 MiB decoded-reference cache is bounded, invalidated on replacement/deletion,
and cleared under memory pressure. Callers only receive independent recyclable copies.

There is one reference per topic/state; no external game assets are bundled or downloaded.
Real game reference count in a clean install is zero until the user supplies reference images.
Manual multi-instance detection shows bounded candidates, not verified identities.
The automation batch still refuses ambiguous or conflicting matches and keeps its strict thresholds.
See VISION.md for technical limits and device verification requirements.
