# OBES duyuru arşivleri cihaz testi

18 Aralık 2026 · POCO X3 NFC · Android 17 · OBES Test

Telefon, üniversitenin ana duyuru sayfasını ve 40 programa hizmet veren 27 bölüm ve MYO arşivini doğrudan okudu. İlk sayfa ile varsa ikinci sayfa kontrol edildi. **28 arşivin 27’sinde başlıklar bulundu.** Felsefe listesinin boş olduğu doğrulandı. Mimarlık arşivinde 8 kayıt vardı. Bu iki arşivde ikinci sayfa bulunmuyordu.

İlk sayfalarda 424, ikinci sayfalarda 404 duyuru okundu. 729 duyuruda kısa özet vardı. Son sütun her kaynak içindeki benzersiz duyuru adreslerini sayar. Aynı duyuru farklı sitelerde görünebilir. Sayılar test anına aittir.

| Arşiv | İlk sayfa | İkinci sayfa | Özetli | Benzersiz adres |
| --- | ---: | ---: | ---: | ---: |
| [Samsun Üniversitesi](https://samsun.edu.tr/k/duyurular/) | 16 | 16 | 11 | 32 |
| [Teknik Bilimler MYO (7 program)](https://teknikbilimlermyo.samsun.edu.tr/k/duyurular/) | 16 | 16 | 32 | 32 |
| [Biyomedikal Mühendisliği](https://biyomedikalmuhendisligi.samsun.edu.tr/k/duyurular/) | 16 | 16 | 28 | 32 |
| [Kavak MYO (8 program)](https://kavakmyo.samsun.edu.tr/k/duyurular/) | 16 | 16 | 32 | 32 |
| [Coğrafya](https://cografya.samsun.edu.tr/k/duyurular/) | 16 | 16 | 31 | 32 |
| [Denizcilik İşletmeleri Yönetimi](https://denizcilikisletmeleri.samsun.edu.tr/k/duyurular/) | 16 | 16 | 30 | 32 |
| [Ekonomi ve Finans](https://ekonomivefinans.samsun.edu.tr/k/duyurular/) | 16 | 16 | 31 | 32 |
| [Elektrik – Elektronik Mühendisliği](https://elektrikelektronikmuhendisligi.samsun.edu.tr/k/duyurular/) | 16 | 16 | 22 | 32 |
| [Endüstri Mühendisliği](https://endustrimuhendisligi.samsun.edu.tr/k/duyuru/) | 16 | 16 | 32 | 32 |
| [Felsefe](https://felsefe.samsun.edu.tr/k/duyurular/) | 0 | 0 | 0 | 0 |
| [Havacılık ve Uzay Mühendisliği](https://hum.samsun.edu.tr/k/duyuru/) | 16 | 16 | 31 | 32 |
| [Makine Mühendisliği](https://makinemuhendisligi.samsun.edu.tr/k/duyurular/) | 16 | 16 | 32 | 32 |
| [Mimarlık](https://mtf.samsun.edu.tr/k/duyurular-2/) | 8 | 0 | 3 | 8 |
| [Psikoloji](https://psikoloji.samsun.edu.tr/k/duyurular/) | 16 | 16 | 28 | 32 |
| [Sağlık Yönetimi](https://saglikyonetimi.samsun.edu.tr/k/duyurular/) | 16 | 16 | 7 | 32 |
| [Siyaset Bilimi ve Kamu Yönetimi](https://siyasetbilimi.samsun.edu.tr/k/duyurular/) | 16 | 16 | 32 | 32 |
| [Sosyoloji](https://sosyoloji.samsun.edu.tr/k/duyurular-ve-etkinlikler/) | 16 | 16 | 23 | 32 |
| [Tarih](https://tarih.samsun.edu.tr/k/duyurular/) | 16 | 16 | 32 | 32 |
| [Türk Dili ve Edebiyatı](https://tde.samsun.edu.tr/k/duyurular/) | 16 | 16 | 31 | 32 |
| [Tıp](https://tip.samsun.edu.tr/k/duyurular/) | 16 | 16 | 30 | 32 |
| [Uluslararası Ticaret ve İşletmecilik](https://uti.samsun.edu.tr/k/duyurular/) | 16 | 16 | 28 | 32 |
| [Uçak Bakım ve Onarım](https://ucakbakimveonarim.samsun.edu.tr/k/duyuru/) | 16 | 16 | 31 | 32 |
| [Yapay Zeka ve Veri Mühendisliği](https://yapayzekamuhendisligi.samsun.edu.tr/k/duyurular/) | 16 | 4 | 20 | 20 |
| [Yazılım Mühendisliği](https://yazilimmuhendisligi.samsun.edu.tr/k/duyurular/) | 16 | 16 | 32 | 32 |
| [İklim Bilimi ve Meteoroloji Mühendisliği](https://meteoroloji.samsun.edu.tr/k/duyuru/) | 16 | 16 | 31 | 32 |
| [İlahiyat](https://ilahiyat.samsun.edu.tr/k/duyurular-haberler/) | 16 | 16 | 32 | 32 |
| [İletişim Tasarımı ve Yönetimi](https://iletisimtasarim.samsun.edu.tr/k/duyurular/) | 16 | 16 | 28 | 32 |
| [İngilizce Mütercim ve Tercümanlık](https://mutercim-tercumanlik.samsun.edu.tr/k/duyurular/) | 16 | 16 | 29 | 32 |

## Kontrol yöntemi

- Uygulamanın doğrudan cihazda çalışan okuyucusu, duyuru listesinden başlık, tarih, varsa özet ve ayrıntı adresini aldı. Yalnızca üniversite alanındaki HTTPS adresleri kabul edildi. Harici tarayıcı açılmadı.
- Liste yalnızca başlıkları gösterir. Kartın açtığı pencere tarih, kaynak ve varsa özeti içerir. “Devamı için tıklayınız” düğmesi sayfadaki duyuru kaydına bağlıdır.
- Sentetik testler geçersiz bağlantıları, boş ve hatalı sayfaları, tekrar eden adresleri, sekmeye göre yenilemeyi, hesap ayrımını, ağ hatasında önbelleği ve Room 10 → 11 şemasını kapsar.

## Cihazda veri ve oturum kontrolü

OBES Test mevcut hesap korunarak güncellendi. Uygulama içi test, varsayılan kaynağın OBS olduğunu kontrol etti. Bölüm ve Üniversite için ilk sayfalarda 16, ikinci sayfalardan sonra toplam 32’şer kayıt doğrulandı. OBS duyuruları, hesap seçimi ve sınav takvimi aynı kaldı. Yeni bir uygulama sürecinde her iki kaynağın ikinci sayfası da Room’dan yüklendi.

175 çevrimdışı birim testi geçti. Debug derlemesi ve release Kotlin derlemesi başarılı oldu.

## 19 Aralık 2026 · Dokunmatik arayüz kontrolü

Aynı telefonda OBES Test'in güncel kurulumu ve açık hesap kullanıldı. Ekran hiyerarşisinde aşağıdaki davranışlar doğrulandı.

| Kontrol | Sonuç |
| --- | --- |
| Duyurulara giriş | OBS, Bölüm ve Üniversite sekmeleri göründü. OBS sekmesi “Henüz duyuru bulunmuyor” mesajını gösterdi. |
| Bölüm | Yazılım Mühendisliği listesinde başlığa dokununca uygulama içinde başlık, tarih, kaynak, kısa özet, “Devamı için tıklayınız” ve “Kapat” göründü. |
| Üniversite | Samsun Üniversitesi listesinde bir başlık aynı ayrıntı penceresini açtı. |
| Kapatma | Her iki web sekmesinde de pencere kapatılınca ekrandaki başlıklar ve koordinatları açılıştan öncekiyle aynı kaldı. |
| Yenileme | Üniversite sekmesinin son eşitleme zamanı ilerledi. |
| Sayfalama | Üniversite listesinde aşağı kaydırılıp “Daha fazla göster” seçildi. Önceki başlıklar korunurken yeni başlıklar geldi. Hata mesajı çıkmadı. |

Bağlantı düğmesinin seçili kaydın adresini kullandığı kaynak kodunda kontrol edildi. Harici tarayıcıya geçilmedi. OBS listesi boş olduğu için bu oturumda gerçek bir OBS duyurusunun ayrıntısı açılmadı. Sayfalama sonrasında kaydırılmış konumda ek pencere kontrolüne başlanırken OBES Test ön planda olmadığı için otomasyon durduruldu.
