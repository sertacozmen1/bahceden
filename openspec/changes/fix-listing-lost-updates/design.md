# Design: fix-listing-lost-updates

> Her `D<n>` maddesi archive'dan önce `docs/adr/` altına ADR olur (`AGENTS.md` K1 / §5.2): D1 → ADR-114, D2 → ADR-115, D3 → ADR-116.
> Çerçeve: [ADR-007](../../../docs/adr/007-query-level-ownership-scoping.md) (sahiplik sorguda), [ADR-066](../../../docs/adr/066-payment-redirect-verify-lock-stock-on-success.md) (stok kilitle düşer), [ADR-038](../../../docs/adr/038-listings-publish-immediately-with-admin-takedown.md) (admin kaldırma).

## Bugünkü durum

- `ProductRepository.findAllForUpdate` ödeme ve iptalde satırı kilitler. `ListingService.ownProduct` ve `ProductModerationService.decide` kilitlemez.
- `Product`'ta `@Version` ve `@DynamicUpdate` yoktur: yalnızca `updated_at` değişse bile bütün kolonlar, okunduğu andaki değerleriyle yazılır.
- `addPhoto` satırı okur, sonra fotoğrafı işler. Aradaki pencere büyük fotoğrafta saniyeleri bulur.
- `ListingForm` stoğu her kayıtta gönderir. Kutu `defaultValue` ile dolar: `router.refresh()` yeni veriyi getirse de kutudaki sayı eski kalır.

## Kararlar

### D1 · İlanı değiştiren her işlem ürün satırını kilitler

- `ProductRepository`'ye iki sorgu eklenir, ikisi de `PESSIMISTIC_WRITE`:
  - `findOwnForUpdate(id, sellerId)`: satıcı işlemleri; sahiplik koşulu sorgudadır, başkasının ilanı boş döner (404).
  - `findByIdForUpdate(id)`: admin denetimi.
- `update`, `addPhoto`, `deletePhoto`, `reorderPhotos`, `transition` ve admin `remove` / `reinstate` bunları kullanır. Okuma (`getOwn`, `listOwn`) kilitlemez.
- **`addPhoto` sırası:** satıcı kapısı → `existsByIdAndSellerId` → fotoğraf sayısı ön kontrolü → fotoğrafı işle → **satırı kilitle** → fotoğraf sayısını yeniden denetle → dosyaları yaz ve kaydet.
  - İlk adım `Product` entity'sini **yüklemez**. Aynı transaction'da önce kilitsiz yüklenen entity, sonraki kilitli sorguda Hibernate tarafından tazelenmez; kilit alınır ama eski değer yazılırdı.
  - Kilit altındaki ikinci sayım, eşzamanlı yüklemelerin 5 sınırını aşmasını ve aynı sırayı almasını da önler.
- **Kilit sırası:** ilan işlemleri tek ürün satırı kilitler ve sipariş satırı kilitlemez. Ödeme ve iptal önce siparişi, sonra ürünleri kimlik sırasıyla kilitler. Döngü oluşmaz.
- **Admin e-postası:** metin transaction içinde hazırlanır, gönderim commit'ten sonra yapılır. Bugün gönderim transaction içindedir; satır kilitlenince yavaş SMTP o ürünün ödemesini bekletirdi. Gönderim hatasının kararı geri almaması (ADR-019) aynen geçerlidir.

**Gerekçe:** Stokla ilgili diğer iki akış zaten bu yöntemi kullanır; tek yöntem kalır. Bekleyen işlem güncel satırı okur, durum geçişi de güncel duruma göre denetlenir.

**Reddedilen alternatifler:**
- (a) **`@Version` (iyimser kilit):** şema değişikliği ister. Çakışmada işlem hata alır: satış anında fotoğraf yükleyen satıcı veya ödemesi tamamlanan alıcı yeniden denemek zorunda kalır.
- (b) **Yalnızca `@DynamicUpdate`:** 2. ve 3. senaryoyu kapatır, ama durum geçişi hâlâ eski duruma göre karar verir ve fotoğraf sınırı yarışa açık kalır. Koruma görünmez bir eşleme ayarına dayanır.
- (c) **`addPhoto`'da kilidi en başta almak:** en basit kod, ama alıcının ödemesi fotoğraf işlemeyi bekler.

### D2 · Stok, satıcının gördüğü değerle karşılaştırılarak yazılır

`ListingRequest`'e isteğe bağlı `expectedStockQuantity` eklenir: satıcının düzenlemeye başlarken gördüğü stok. Karşılaştırma D1'in kilidi altında yapılır.

| `expectedStockQuantity` | Koşul | Sonuç |
|---|---|---|
| Gönderilmedi | - | `stockQuantity` olduğu gibi yazılır (bugünkü davranış) |
| Gönderildi | `stockQuantity` = beklenen | Satıcı stoğa dokunmadı: stok **değişmez**, diğer alanlar yazılır |
| Gönderildi | `stockQuantity` ≠ beklenen, güncel stok = beklenen | Yeni stok yazılır |
| Gönderildi | `stockQuantity` ≠ beklenen, güncel stok ≠ beklenen | `409 PRODUCT_STOCK_CHANGED`; **hiçbir alan** yazılmaz |

- Hata, `stockQuantity` alan hatası taşır; form onu stok kutusunun altında gösterir. Metin: "Stok bu arada değişti. Güncel stoğu kontrol edip yeniden kaydedin."
- Yeni ilanda alan yok sayılır. Negatif değer alan hatasıdır.

**Gerekçe:** Sık görülen durumda (satıcı başka bir alanı değiştiriyor) satıcı hiçbir şey fark etmez. Yalnızca gerçek çakışmada karar sorulur. Alan ekleyicidir; `stockQuantity`'nin zorunluluğu değişmez.

**Reddedilen alternatifler:**
- (a) **Stoğu yalnızca değiştiyse göndermek:** stoğu değiştiren satıcı, aradaki satışları yine ezer; ayrıca `required` değişikliği ister (§9).
- (b) **Fark göndermek ("+5"):** satıcı eldeki miktarı sayar ve yazar; fark hesabı ona yük ve hata kaynağıdır.
- (c) **Bütün ilan için sürüm (`updatedAt` / ETag):** her satış `updated_at`'i değiştirir; açıklamasını düzelten satıcı ilgisiz bir çakışma alır.
- (d) **Ayrı stok ucu ve ekranı:** daha büyük değişiklik; karşılaştırma ihtiyacını da kaldırmaz.

**Bedeli:** Satıcı gördüğü sayının aynısını bilerek onaylamak isterse (ekranda 10, sayımda 10, bu arada 3 satılmış) bu "dokunmadı" sayılır ve stok 7 kalır. Kayıttan sonra kutuda 7 görünür.

### D3 · `web`: dokunulmamış stok kutusu sunucudaki stoğu gösterir

- Form iki durum tutar: satıcının yazdığı metin ve yazmaya başladığı anda gördüğü stok (taban). İkisi de başta boştur.
- **Dokunulmadıysa** kutu `listing.stockQuantity`'yi gösterir; istek onu hem stok hem beklenen olarak gönderir.
- **Yazmaya başlayınca** o anki stok taban olur. Sayfa başka bir nedenle yenilense de (örneğin fotoğraf yükleme) taban değişmez.
- **Kayıt başarılıysa** ikisi de temizlenir ve sayfa yenilenir; kutu sunucudaki stoğu gösterir.
- **`PRODUCT_STOCK_CHANGED` gelirse** yazılan sayı korunur, taban temizlenir, sayfa yenilenir ve kutunun altında "Şu anki stok: N" görünür. Satıcı yeniden kaydederse bu bilinçli bir karardır. Arada bir satış daha olduysa yine 409 alır.
- `listingBodyFrom` yeni alanı `api`'ye iletir; bu beyaz listeye eklenmezse koruma sessizce devre dışı kalır, bu yüzden testle sabitlenir.

**Gerekçe:** Tabanı doğrudan `listing` prop'undan almak yetmezdi: ilk kayıttan sonra prop 7 olur, kutuda 10 kalır ve ikinci kayıt "satıcı 7'yi 10 yaptı" diye okunurdu.

**Reddedilen alternatifler:**
- (a) **Yenilemede formu `key` ile sıfırlamak:** fotoğraf yükleyen satıcının henüz kaydetmediği alanlar silinir.
- (b) **Çakışmada otomatik yeniden denemek:** satıcının kararını sormadan stoğu ezer.

## Test etkisi

Yeni `api` testleri `critical`, Testcontainers üzerinde:

- Sayfa açıkken 3 satılır, yalnızca açıklama kaydedilir → stok 7, açıklama yeni.
- Satıcı stoğu değiştirir, bu arada satış olmuştur → 409, alan hatası `stockQuantity`, hiçbir alan değişmez.
- Satıcı stoğu değiştirir, satış yoktur → yeni stok yazılır. Beklenen gönderilmezse bugünkü davranış sürer.
- Fotoğraf işlenirken satış → stok 7. Fotoğraf işlenirken admin kaldırma → ilan `REMOVED` kalır, fotoğraf eklenir.
- Fotoğraf işlenirken ödeme beklemeden tamamlanır.
- 4 fotoğraflı ilana eşzamanlı iki yükleme → biri eklenir, diğeri `PRODUCT_PHOTO_LIMIT_REACHED`.
- Admin e-postası commit'ten sonra gider; gönderim başarısızsa karar geçerli kalır.
- Başkasının ilanına fotoğraf ve güncelleme → 404 (mevcut testler korunur).

Yarış testleri `Thread.sleep` ile değil, `PhotoProcessor` içinde bekleten bir test dublörü ve `CountDownLatch` ile kurulur.

`web`: dokunulmamış stok kutusu yenilemede güncellenir; art arda iki kayıt stoğu ezmez; yazılmış stok yenilemede korunur; 409'da alan hatası ve güncel stok görünür; `listingBodyFrom` alanı iletir.

**Etkilenen mevcut testler:** `ListingForm.test.tsx` ve BFF rota testi (gövdeye yeni alan), `ProductModerationTest` (e-posta zamanı), `OpenApiContractTest`.

## Risks / Trade-offs

- Aynı üründe ilan işlemi ile ödeme birbirini bekler; bekleme kısa bir veritabanı yazımı kadardır.
- Yüklenen fotoğraf, ilan işleme sırasında 5 sınırına ulaşırsa boşuna işlenmiş olur. Nadirdir.
- Ürünü değiştiren yeni bir akış kilidi atlayabilir. ADR-114 kuralı yazar; `ProductRepository` Javadoc'u da söyler.

## Migration Plan

Şema ve veri değişmez. Önce `api`, sonra `web` yayınlanır: eski `web` yeni `api` ile bugünkü gibi çalışır. Geri alma: commit'lerin geri alınması.

## Open Questions

Yok.
