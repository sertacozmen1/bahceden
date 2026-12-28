## MODIFIED Requirements

### Requirement: Onaylı satıcı ilan oluşturur ve düzenler

Sistem, satıcı kaydı `APPROVED` olan bir hesabın ürün ilanı oluşturmasını ve kendi ilanlarını listeleyip düzenlemesini SHALL sağlar. İlanda şunlar bulunur:

- ad;
- isteğe bağlı açıklama;
- satış birimi (`KILOGRAM`, `PIECE`, `BUNCH`);
- kuruş cinsinden birim fiyat;
- stok miktarı;
- **kargoya verme süresi** (1, 2 veya 3 iş günü).

Kargoya verme süresi istekte gönderilmezse yeni ilanda 2 iş günü olur; güncellemede mevcut değer korunur. Yeni ilan `DRAFT` durumunda açılır ve vitrinde görünmez. Güncellemede istemci, satıcının gördüğü stoğu da gönderebilir. Gönderilen stok bu değerle aynıysa stok değişmez; farklıysa yalnızca güncel stok hâlâ satıcının gördüğü değerse yazılır.

Her işlem önce onaylı satıcı kapısından, sonra sorgu seviyesindeki sahiplik denetiminden geçer.

#### Scenario: Taslak ilan oluşturma
- **WHEN** onaylı satıcı kurallara uyan bir ilan gönderir
- **THEN** ilan `DRAFT` durumunda oluşur, satıcının ilan listesinde görünür ve vitrinde görünmez

#### Scenario: Kargoya verme süresi verilmeden ilan
- **WHEN** onaylı satıcı kargoya verme süresi belirtmeden yeni bir ilan oluşturur
- **THEN** ilanın kargoya verme süresi 2 iş günü olur

#### Scenario: Onaylı olmayan satıcı
- **WHEN** satıcı kaydı olmayan, bekleyen, reddedilen veya askıdaki bir hesap ilan uçlarından birini çağırır
- **THEN** istek 403 ile reddedilir ve hiçbir ilan oluşmaz veya değişmez

#### Scenario: Başkasının ilanı
- **WHEN** onaylı satıcı başka bir satıcının ilanını görmeye, düzenlemeye veya ona fotoğraf yüklemeye çalışır
- **THEN** istek 404 ile reddedilir ve ilanın varlığı açığa çıkmaz

#### Scenario: Kurala uymayan alanlar
- **WHEN** ad eksik veya çok uzundur, fiyat sıfır ya da negatiftir, stok negatiftir, birim tanınmaz veya kargoya verme süresi 1–3 dışındadır
- **THEN** istek alan bazlı doğrulama hatasıyla reddedilir ve ilan değişmez

#### Scenario: Yayındaki ilanı düzenleme
- **WHEN** satıcı yayındaki ilanının fiyatını veya stokunu değiştirir
- **THEN** değişiklik kaydedilir ve vitrinde hemen görünür; ilan yayında kalır

#### Scenario: Satış sırasında başka alan düzenlenir
- **WHEN** satıcı düzenleme sayfasında stoğu 10 görür, bu sırada 3 adet satılır ve satıcı stoğa dokunmadan açıklamayı kaydeder
- **THEN** açıklama kaydedilir ve stok 7 kalır

#### Scenario: Satış sırasında stok düzenlenir
- **WHEN** satıcı stoğu 10 görürken 3 adet satılır ve satıcı stoğu 15 yapıp kaydeder
- **THEN** istek çakışma hatasıyla reddedilir, ilanın hiçbir alanı değişmez ve satıcıya güncel stok gösterilir

#### Scenario: Çakışmadan sonra yeniden kaydetme
- **WHEN** satıcı güncel stoğu gördükten sonra yeni stoğu yeniden kaydeder ve bu arada stok değişmemiştir
- **THEN** satıcının yazdığı stok kaydedilir

## ADDED Requirements

### Requirement: Eşzamanlı ilan değişiklikleri birbirini ezmez

Satıcının ilan işlemleri, admin denetimi, ödeme ve sipariş iptali aynı ilanı aynı anda değiştirdiğinde sistem her değişikliği SHALL korur: bir işlem, başka bir işlemin yazdığı stoğu veya durumu eski değerine döndürmez. Durum geçişi ilanın güncel durumuna göre denetlenir. Fotoğraf işlenirken aynı ürünün ödemesi beklemez.

#### Scenario: Fotoğraf yüklenirken satış
- **WHEN** stoğu 10 olan ilana yüklenen fotoğraf işlenirken 3 adet satılır
- **THEN** fotoğraf eklenir, stok 7 kalır ve ödeme fotoğrafın işlenmesini beklemez

#### Scenario: Fotoğraf yüklenirken kaldırma
- **WHEN** yayındaki ilana yüklenen fotoğraf işlenirken admin ilanı kaldırır
- **THEN** fotoğraf eklenir ve ilan `REMOVED` kalır

#### Scenario: Eşzamanlı fotoğraf yükleme
- **WHEN** 4 fotoğrafı olan ilana aynı anda iki fotoğraf yüklenir
- **THEN** biri eklenir, diğeri reddedilir ve ilanın 5 fotoğrafı olur
