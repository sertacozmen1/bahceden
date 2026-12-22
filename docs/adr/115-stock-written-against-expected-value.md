# [ADR-115] İlan güncellemesinde stok, satıcının gördüğü değerle karşılaştırılarak yazılır

**Tarih:** 2026-12-22
**Durum:** Accepted · change `fix-listing-lost-updates` D2

---

## Context

İlan formu her kayıtta stoku da gönderir. Satıcı sayfayı açtığında stok 10 iken 3 adet satılır ve satıcı yalnızca açıklamayı değiştirirse, istek stoku 10'a geri yazıyordu. [ADR-114](114-listing-writes-lock-product-row.md)'ün kilidi bunu önlemez: istek zaten eski değeri taşır. Sonuç, elde olmayan ürünün satılmasıdır.

## Decision

`ListingRequest`'e isteğe bağlı `expectedStockQuantity` eklenir: satıcının ekranda gördüğü stok. Karşılaştırma satır kilidi altında yapılır.

| Beklenen | Koşul | Sonuç |
|---|---|---|
| Gönderilmedi | - | `stockQuantity` olduğu gibi yazılır |
| Gönderildi | `stockQuantity` = beklenen | Stok değişmez; diğer alanlar yazılır |
| Gönderildi | farklı, güncel stok = beklenen | Yeni stok yazılır |
| Gönderildi | farklı, güncel stok ≠ beklenen | `409 PRODUCT_STOCK_CHANGED` (`stockQuantity` alan hatasıyla); hiçbir alan yazılmaz |

**Değerlendirilen ve reddedilen alternatifler:**

| Alternatif | Neden reddedildi |
|---|---|
| Stoku yalnızca değiştiyse göndermek | Stoku değiştiren satıcı aradaki satışı yine ezer; `required` değişikliği ister |
| Fark göndermek ("+5") | Satıcı eldekini sayar ve yazar; fark hesabı ona yük ve hata kaynağıdır |
| Bütün ilan için sürüm (`updatedAt` / ETag) | Her satış ilanı değiştirir; açıklama düzelten satıcı ilgisiz çakışma alır |
| Ayrı stok ucu ve ekranı | Daha büyük değişiklik; karşılaştırma ihtiyacını kaldırmaz |

## Consequences

### Olumlu
- Başka alan düzenleyen satıcı satışları ezmez ve hiçbir şey fark etmez.
- Karar yalnızca gerçek çakışmada sorulur.
- Sözleşme değişikliği ekleyicidir.

### Olumsuz
- Alanı göndermeyen istemcide eski davranış sürer. Bugün tek istemci `web`'dir; geçişte yalnızca eski sayfası açık kalan satıcı etkilenir.
- Satıcı gördüğü sayının aynısını bilerek onaylarsa bu "dokunmadı" sayılır; kayıttan sonra kutuda güncel stok görünür.

### Nötr / Trade-off
- Ad, açıklama ve fiyatta son kaydeden geçerlidir; bu alanları satıcıdan başkası değiştirmez.
