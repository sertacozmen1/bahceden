# [ADR-114] İlanı değiştiren her işlem ürün satırını kilitler; fotoğraf işleme ve e-posta kilidin dışındadır

**Tarih:** 2026-12-22
**Durum:** Accepted · change `fix-listing-lost-updates` D1 · [ADR-066](066-payment-redirect-verify-lock-stock-on-success.md)'nın kilidini ilan işlemlerine genişletir

---

## Context

Ürün satırını ödeme, sipariş iptali, satıcının ilan işlemleri ve admin denetimi değiştirir. Yalnızca ilk ikisi satırı kilitliyordu. Hibernate değişen ürünün bütün kolonlarını, okunduğu andaki değerleriyle yazar. Bu yüzden 2026-12-22 denetiminde iki kayıp testle üretildi:

- fotoğraf işlenirken 3 adet satıldı; stok 7 yerine 10 oldu;
- fotoğraf işlenirken admin ilanı kaldırdı; ilan yeniden `PUBLISHED` oldu.

Büyük fotoğrafta okuma ile yazma arasındaki süre saniyeleri bulur.

## Decision

1. Satıcının ilan işlemleri (`update`, `addPhoto`, `deletePhoto`, `reorderPhotos`, yayın geçişleri) `findOwnForUpdate`, admin kaldırma ve yeniden açma `findByIdForUpdate` ile okur (`PESSIMISTIC_WRITE`). Sahiplik koşulu kilitli sorgudadır ([ADR-007](007-query-level-ownership-scoping.md)). Okuma uçları kilitlemez.
2. **Kural:** ürünü değiştiren yeni her akış satırı `…ForUpdate` sorgusuyla okur.
3. `addPhoto` fotoğrafı satırı kilitlemeden **önce** işler. Ön denetim `existsByIdAndSellerId` ile yapılır ve entity yüklemez: aynı transaction'da önce kilitsiz yüklenen ürünü Hibernate kilitli sorguda tazelemez. Fotoğraf sınırı kilit altında yeniden denetlenir.
4. Kaldırma ve yeniden açma e-postası commit'ten sonra gönderilir; yavaş SMTP ürün satırını kilitli tutmaz. Gönderim hatası kararı geri almaz ([ADR-019](019-email-via-smtp-provider-agnostic.md)).
5. **Kilit sırası:** ilan işlemi tek ürün satırı kilitler, sipariş satırı kilitlemez. Ödeme ve iptal önce siparişi, sonra ürünleri kimlik sırasıyla kilitler; döngü oluşmaz.

**Değerlendirilen ve reddedilen alternatifler:**

| Alternatif | Neden reddedildi |
|---|---|
| `@Version` (iyimser kilit) | Şema değişikliği ister; satış anında fotoğraf yükleyen satıcı veya ödemesi tamamlanan alıcı hata alır |
| Yalnızca `@DynamicUpdate` | İki kaybı kapatır, ama durum geçişi eski duruma göre karar verir ve fotoğraf sınırı yarışa açık kalır |
| `addPhoto`'da kilidi en başta almak | Alıcının ödemesi fotoğraf işlemeyi bekler |

## Consequences

### Olumlu
- Satışın düşürdüğü stok ve adminin kararı ilan işlemleriyle geri dönmez.
- Eşzamanlı iki yükleme 500 yerine doğru sonucu verir: yer varsa ikisi de eklenir, yoksa biri 409 alır.

### Olumsuz
- Aynı üründe ilan işlemi ile ödeme birbirini kısa süre bekler.
- Kural derleyiciyle zorlanmaz; yeni bir akış kilidi atlayabilir. `ProductRepository` Javadoc'u ve testler hatırlatır.
- Karar commit olduktan sonra süreç düşerse kaldırma e-postası gitmeyebilir.

### Nötr / Trade-off
- Sınır dolduğu için reddedilen eşzamanlı fotoğraf boşuna işlenmiş olur; nadirdir.
