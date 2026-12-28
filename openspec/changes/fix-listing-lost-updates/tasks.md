# Tasks: fix-listing-lost-updates

> Her faz **tek başına çalışır durumda** bırakılır (`AGENTS.md` K5). Kutu yalnızca gerçekten biten iş için işaretlenir (K6).
> Yeni paket yok (K7). Şema değişmez. Çalışma dalı güncel `origin/main`'den açılır.

## Faz 1 · `api`: ürün satırı kilitlenir (D1)

- [x] 1.1 **Başlangıç:** `./mvnw -B verify` koşulur ve sonucu kaydedilir. (2026-12-22 denetiminde Docker kapandığı için tamamlanamadı; ilk 66 test yeşildi.) (2026-12-22: 384 test, 0 hata.)
- [x] 1.2 **Önce testler (`critical`, kırmızı):** fotoğraf işlenirken satış; fotoğraf işlenirken admin kaldırma; eşzamanlı iki yüklemede 5 sınırı; ödemenin fotoğraf işlemeyi beklememesi. (`ListingConcurrencyTest`; dördü de beklenen nedenle kırmızı: stok 10, durum `PUBLISHED`, ikinci yükleme 500, e-posta commit'ten önce.)
- [x] 1.3 `ProductRepository`: `findOwnForUpdate`, `findByIdForUpdate`, `existsByIdAndSellerId`; Javadoc'ta "ürünü değiştiren akış satırı kilitler" kuralı.
- [x] 1.4 `ListingService`: değiştiren metotlar kilitli sorguyu kullanır; `addPhoto` fotoğrafı kilitten önce işler ve sayıyı kilit altında yeniden denetler.
- [x] 1.5 `ProductModerationService`: kilitli okuma; e-posta commit'ten sonra. Test: e-posta zamanı ve gönderim hatası.
- [x] 1.6 **Doğrulama:** 1.2 testleri yeşil; `./mvnw -B verify` temiz. (Dilim testleri 32/32; tam `verify` 2.6'da.)

## Faz 2 · Stok beklenen değerle yazılır: sözleşme, `api`, `web` (D2, D3)

- [x] 2.1 **Önce testler (`critical`, kırmızı):** D2 tablosunun dört satırı; reddedilen istekte hiçbir alanın değişmemesi; negatif beklenen değer.
- [x] 2.2 `ListingRequest.expectedStockQuantity` (`@Schema` açıklama ve örnek); `ApiErrorCode.PRODUCT_STOCK_CHANGED` (409); `messages.properties` + `messages_en.properties`; `ListingService.update`.
- [x] 2.3 `OpenApiContractTest -Dopenapi.write=true` ile `openapi.yaml`; `npm run gen:api`.
- [x] 2.4 `ListingForm`: D3 durumları; `listingBodyFrom` yeni alan; `tr.json` + `en.json` "Şu anki stok" metni. (`FormField` isteğe bağlı `value` / `onValueChange` aldı.)
- [x] 2.5 `web` testleri: design.md "Test etkisi" listesi.
- [x] 2.6 **Doğrulama:** `./mvnw -B verify`; `npm run lint`, `typecheck`, `test`, `build` temiz. (392 `api`, 322 `web` testi, 0 hata; lint, typecheck, build temiz.)

## Faz 3 · Uçtan uca doğrulama ve doküman

- [x] 3.1 `docker compose up -d --build`: iki tarayıcı oturumunda düzenleme sayfası açıkken satın alma; açıklama kaydı stoğu değiştirmez; stok kaydı çakışma mesajını ve güncel stoğu gösterir. 375 ve 1440 px, Türkçe ve İngilizce. (Ayrı compose projesi ve boş volume. Tarayıcıda satıcı, satın almalar `api` üzerinden: 10 → 3 satış → açıklama kaydı → 7; 2 satış → stok 20 → çakışma, "Şu anki stok: 5" → yeniden kayıt → 20. İngilizce çakışma 375 ve 1440 px'de; yatay taşma yok.)
- [x] 3.2 ADR-114, ADR-115, ADR-116 + `docs/adr/index.md` + `docs/.tools/mkdocs.yml`; ADR-066'ya not.
- [x] 3.3 `docs/reference/02-api-reference.md` (alan, hata kodu); `docs/features/urun-ilanlari.md` Tarihçe; `docs/features/index.md`; `00-current-state.md`. `./docs/.tools/serve.sh --build` temiz.
