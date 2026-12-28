# [ADR-116] İlan formu, satıcının yazmaya başlarken gördüğü stoku tutar; dokunulmamış kutu sunucudaki stoku gösterir

**Tarih:** 2026-12-22
**Durum:** Accepted · change `fix-listing-lost-updates` D3

---

## Context

[ADR-115](115-stock-written-against-expected-value.md) formdan "satıcının gördüğü stok"u ister. Stok kutusu `defaultValue` ile doluyordu: sayfa yenilenince (kayıt veya fotoğraf yükleme sonrası) form yeni veriyi alır ama kutuda eski sayı kalır. Beklenen değer doğrudan yeni veriden alınsaydı ikinci kayıt "satıcı 7'yi 10 yaptı" diye okunur ve satış yine ezilirdi.

## Decision

- **Dokunulmadıysa** kutu sunucudaki stoku gösterir; istek onu hem stok hem beklenen olarak gönderir. Kaydın yanıtı, sayfa yenilenene kadar daha güncel veri sayılır (`updatedAt` ile).
- **Yazmaya başlayınca** o anda görülen stok saklanır; sayfa yenilense de değişmez.
- **`PRODUCT_STOCK_CHANGED`** gelirse yazılan sayı kalır, sayfa yenilenir, kutunun altında "Şu anki stok: N" görünür. Yeniden kayıt bu değere dayanır.
- `listingBodyFrom` alanı `api`'ye iletir; iletildiği testle sabittir.

**Değerlendirilen ve reddedilen alternatifler:**

| Alternatif | Neden reddedildi |
|---|---|
| Yenilemede formu `key` ile sıfırlamak | Satıcının kaydetmediği alanlar silinir |
| Çakışmada otomatik yeniden denemek | Kararı sormadan stoku ezer |

## Consequences

### Olumlu
- Art arda kayıtlar ve fotoğraf yükleme sonrası kayıtlar satışı ezmez.
- Satıcı çakışmada güncel sayıyı görerek karar verir.

### Olumsuz
- `FormField` artık değeri çağıranın tuttuğu kullanımı da destekler; form içinde iki alan türü vardır.

### Nötr / Trade-off
- Fiyat ve metin alanları bugünkü gibi yalnızca sayfa açılışında dolar.
