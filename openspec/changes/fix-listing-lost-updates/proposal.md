# fix-listing-lost-updates

**Durum:** Onaylandı (2026-12-22, proje sahibi); Faz 1–3 uygulandı, spec sync yapıldı. Archive proje sahibinin onayını bekliyor (`AGENTS.md` §5.3, §9).

> `KALANLAR.md`'deki hiçbir maddeye bağlı değildir. [ADR-066](../../../docs/adr/066-payment-redirect-verify-lock-stock-on-success.md) (stok ödeme tamamlanınca kilitle düşer) ve [ADR-038](../../../docs/adr/038-listings-publish-immediately-with-admin-takedown.md) (admin ilanı kaldırabilir) aynen geçerlidir. Bu change, ikisinin ilan düzenleme yolunda delinmesini kapatır.

## Why

Ürün satırını dört akış değiştirir: ödeme, sipariş iptali, satıcının ilan işlemleri ve admin denetimi. Yalnızca ilk ikisi satırı kilitler. Satıcı ve admin işlemleri satırı kilitsiz okur, Hibernate de değişmeyen kolonlar dahil bütün satırı geri yazar. 2026-12-22 denetiminde üç sonuç testle üretildi:

| # | Senaryo | Beklenen | Olan |
|---|---|---|---|
| 1 | Stok 10. Satıcı düzenleme sayfasını açar, 3 adet satılır, satıcı yalnızca açıklamayı değiştirip kaydeder | Stok 7 | Stok 10 |
| 2 | Fotoğraf işlenirken 3 adet satılır | Stok 7 | Stok 10 |
| 3 | Fotoğraf işlenirken admin ilanı kaldırır (yanıt 200, `REMOVED`) | `REMOVED` | `PUBLISHED` |

İlk ikisi olmayan ürünün satılmasına yol açar: alıcı öder, satıcı gönderemez. Üçüncüsü admin kararını sessizce geri alır. Birinci senaryo bir zamanlama yarışı değildir; sayfanın açık kaldığı süre içinde satış olması yeterlidir.

## What Changes

- **`api`:**
  - İlanı değiştiren bütün satıcı ve admin işlemleri ürün satırını kilitleyerek okur (D1). Fotoğraf, kilit alınmadan önce işlenir; ödeme fotoğraf işlemeyi beklemez.
  - Güncelleme isteğine isteğe bağlı `expectedStockQuantity` alanı eklenir (D2): satıcının ekranda gördüğü stok. Satıcı stoğa dokunmadıysa stok değişmez. Dokunduysa ve stok bu arada değiştiyse istek `409 PRODUCT_STOCK_CHANGED` ile reddedilir.
  - İlan kaldırma ve yeniden açma e-postası transaction bittikten sonra gönderilir; SMTP beklerken ürün satırı kilitli kalmaz.
- **`web`:** İlan formu gördüğü stoğu gönderir, dokunulmamış stok kutusu her zaman güncel stoğu gösterir, çakışmada satıcıya güncel stok gösterilir (D3).
- **Sözleşme:** yeni isteğe bağlı alan ve yeni hata kodu. Ekleyici; kırıcı değil.

## Capabilities

- **Değişen:** `product-listings`
  - "Onaylı satıcı ilan oluşturur ve düzenler": stok yalnızca satıcı değiştirdiyse ve gördüğü değer güncelse yazılır.
  - Yeni gereksinim: "Eşzamanlı ilan değişiklikleri birbirini ezmez".

## Impact

| Katman | Etkilenir mi? | Ne değişir? |
|---|---|---|
| `api/` | Evet | `ProductRepository` (iki kilitli sorgu, bir varlık sorgusu); `ListingService`; `ProductModerationService`; `ListingRequest.expectedStockQuantity`; `Product.update`; `ApiErrorCode.PRODUCT_STOCK_CHANGED`; `messages*.properties`; testler (`critical`) |
| `web/` | Evet | `ListingForm`; `listingBodyFrom` (BFF beyaz listesi); `messages/tr.json`, `en.json`; testler |
| DB | Hayır | Şema ve mevcut veri değişmez |
| `shared/` | Evet | `openapi.yaml` yeniden üretilir (alan + 409 açıklaması) |
| `docs/` | Evet | ADR-114…116; `02-api-reference.md`; `urun-ilanlari.md` ve `features/index.md`; `00-current-state.md` |

## Bağımlılık

Yeni paket yok (K7).

## Kişisel veri (K10)

Yeni kişisel veri yok. Yetkilendirme değişmez: onaylı satıcı kapısı ve sorgu seviyesinde sahiplik aynen kalır, kilitli sorgu da satıcı kimliğini taşır.

## Non-goals

- Geçmişte bozulmuş stokları düzeltmek. Hangi değerin doğru olduğu kayıtlardan bilinemez; satıcı stoğunu kendisi doğrular.
- Aynı satıcının iki sekmeden ad, açıklama veya fiyat değiştirmesi: son kaydeden geçerlidir. Bu alanları satıcıdan başkası değiştirmez.
- Sepet ile ödeme arasında değişen fiyat, `Idempotency-Key` ve adres uyuşmazlığı, iptal ile kargo sorgusunun kilitlenmesi ve denetimin diğer bulguları. Bunlar ayrı işlerdir.
- Fotoğraf işlemenin bellek tüketimi (L26).

## Riskler

- `expectedStockQuantity` göndermeyen istemcide 1. senaryo sürer. Bugün tek istemci `web`'dir; geçişte yalnızca eski sayfası açık kalan satıcı etkilenir, sayfa yenilenince düzelir.
- Aynı ürünü aynı anda değiştiren işlemler sıraya girer. Kilit kısa tutulur: fotoğraf işleme ve e-posta kilidin dışındadır.
