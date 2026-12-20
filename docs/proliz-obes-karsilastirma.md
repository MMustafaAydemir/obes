# Proliz Mobil ve OBES karşılaştırması

16 Aralık 2026 · Proliz Mobil 3.6.0 (30060) · OBES 1.3.0 (4), Git `3c91a42`

> **Güncelleme** • [Cihaz kontrolü, oturum yenileme ve altı veri modeli](proliz-oturum-ve-veri-modelleri.md) ikinci incelemede ele alındı. Aşağıdaki gözlemler ilk statik incelemeye aittir.

## Sonuç

Proliz birden fazla üniversiteye ve kullanıcı rolüne hizmet veren bir kampüs uygulaması. OBES’in güçlü olduğu alan, öğrencinin daha önce eşitlediği akademik verileri bağlantı kesilse de kullanabilmesi ve bu verilerle hesap yapabilmesi. **OBES için ilk önerim sınav takvimini haftalık programla birleştirmek.** Ön koşul, Samsun OBS’de sınav tarihinin, saatinin ve yerinin öğrenciye hangi biçimde sunulduğunu doğrulamak.

En önemli teknik fark veri kaynağı. Proliz paketinde ders ve sınav verilerini adlandırılmış alanlar halinde işleyen mobil servis modelleri görülüyor. OBES üniversitenin web sayfalarını okuyup kendi veri modeline dönüştürüyor. Bu yüzden OBS’deki tablo veya dönem seçici değişirse OBES’in ilgili okuyucusu bozulabilir. Proliz’in kullandığı bir servisin bağımsız istemcilere açık olduğu sonucuna varılamaz.

## Öğrenci açısından farklar

Proliz sütunu paket içindeki işlev izlerini gösterir. Üniversite, fakülte ve rol menüleri değiştirebilir. Bir özelliğin Samsun hesabında açık olduğu ancak çalışma anında doğrulanabilir.

| İşlev | Proliz Mobil | OBES |
|---|---|---|
| Üniversite ve hesap | Üniversite seçimi, öğrenci, öğretim elemanı ve yönetici akışları | Paketli tek gerçek profil Samsun Üniversitesi. Birincil ve ikincil bölüm için ayrı hesaplar, ayrıca sentetik Demo |
| Notlar | Sınav sonuçları, sınıf ortalaması, dönem ortalamaları, AGNO ve transkript | Sınav notları, sınıf ortalaması, resmî AGNO ve desteklenen koşullarda transkriptten dönem ortalaması. Ayrıca not simülatörü |
| Program | Ders programı ve ayrı sınav takvimi. Sınav yeri, tarihi ve konumu için metinler var | Haftalık ders programı var. Ayrı sınav takvimi akışı bulamadım |
| Devamsızlık | Devamsızlık durumu, yoklama geçmişi, yoklamaya katılma ve yoklama başlatma | OBS’deki kayıtları okur, kalan saati ve riski hesaplar. Yoklamaya katılım işlemi yok |
| İletişim | Duyurular, OBS mesajları, mesaj gönderme, bildirimler | Duyuru listesi, okuma durumu, indirilen detayın saklanması ve yerel not bildirimleri |
| Öğrenci işleri | Müfredat, akademik durum, danışman, harç, belgeler ve PDF indirme izleri | Transkript verisini ortalama için kullanır. Genel belge, harç veya müfredat ekranı bulamadım |
| Kampüs | Yemek listesi, yerleşkeler, telefon rehberi, akademik takvim, yapılacaklar ve hatırlatıcılar | Akademik takip odaklı. Bu kampüs modüllerini bulamadım |
| Çevrimdışı erişim | Yerel depolama ve sorgu önbelleği bileşenleri var. Hangi ekranların yeniden başlatma sonrası internetsiz açıldığı belirsiz | Room’daki son eşitleme hesap bazında korunuyor. İndirilmemiş duyuru ayrıntıları bağlantı gerektiriyor |

Proliz’de OBES’in not simülatörüne veya iki bölüm hesabını aynı anda saklama davranışına denk bir akışı doğrulayamadım. Rol seçimi, aynı öğrencinin iki bölümünü ayrı yönetebildiğini tek başına göstermez.

## Proliz nasıl çalışıyor?

1. **Uygulama kabuğu.** Android manifestinde ana Activity ile ona yönlenen 101 alternatif başlatıcı tanımı var. Örneğin `MainActivitysamu` ayrı bir simgeyle tanımlanmış ve varsayılan olarak kapalı. Bu düzen üniversiteye göre simge değiştirmeye uygun. Sayı, desteklenen üniversite sayısını kanıtlamaz.
2. **Arayüz ve menüler.** React Native, Hermes, Reanimated ve React Native Screens kütüphaneleri paketlenmiş. `UniversityListStack`, `StudentTabStack`, `AcademicTabStack`, `ManagerTabStack` ve `UniversityMobileMenuDto` izleri üniversite ve role göre farklı gezinme akışlarını destekliyor. Web modülü ayarları da mevcut.
3. **Oturum ve veri.** Axios, `baseURL`, `TokenDto`, `UniversityTokenDto` ve geçerlilik zamanı alanları var. Aynı işlev içinde oturum durumu, yetkilendirme ve rol referansları görülüyor. Bu bulgular token tabanlı mobil servis kullanımına güçlü işaret. Sunucu topolojisi, oturum yenileme sırası ve her ekranın hangi kaynaktan beslendiği doğrulanmadı.
4. **Akademik yanıtlar.** Not listesi, yoklama listesi ve müfredat dersleri farklı işlevlerde başarı durumuyla birlikte ele alınıyor. Sınav takviminde öğrenci ve öğretim elemanı rol ayrımı görülüyor. Bu, yalnızca çevrilmiş menü başlıklarından daha güçlü bir bulgu.
5. **Yerel durum ve bildirimler.** MMKV, Redux ve QueryClient izleri var. Manifestte React Native Firebase Messaging servisi kayıtlı. Uzaktan bildirim altyapısı mevcut, ancak yeni notların anında bildirildiği doğrulanmadı. Crashlytics kütüphaneleri paketlenmiş. Hangi verilerin iletildiği veya toplamanın etkin olup olmadığı ölçülmedi.
6. **Yoklama.** Kamera, Bluetooth ve konum izinleriyle birlikte VisionCamera, QR, Bluetooth ve şifreli yoklama metinleri bulunuyor. Her yöntem için fakültenin özelliği kapatabildiğini belirten ayrı metinler var. İzin beyanı, konumun ne zaman alındığını veya sunucuya gönderildiğini göstermez.

## OBES nasıl çalışıyor?

- [Samsun profili](../app/src/main/assets/profiles/samsun-universitesi.json) adresleri, seçicileri ve not kurallarını belirliyor. Native girişte güvenlik kodu kullanıcıdan alınıyor. Etkileşimli girişte WebView çerezleri [oturum katmanına](../app/src/main/java/com/obes/app/data/session/) aktarılıyor. Çerezler ile isteğe bağlı kayıtlı giriş bilgileri şifreleniyor. Bu koruma tüm Room dosyasının şifrelendiği anlamına gelmez.
- [WebForms istemcisi](../app/src/main/java/com/obes/app/data/remote/WebFormsPostBackClient.kt) seçim değişikliklerinde form durumunu taşıyor. [Akademik kaynak](../app/src/main/java/com/obes/app/data/academic/ProlizAcademicSources.kt) dönemleri ve devamsızlık sayfalarını dolaşıyor, ders programını okuyor ve sonuçları ilişkilendiriyor. İstek sınırı iki, başlangıçlar arasında en az 400 ms, manuel yenileme aralığı 30 saniye. Çok dönemli hesaplarda tam yenileme bu nedenle uzun sürebilir.
- [RoomAcademicCache](../app/src/main/java/com/obes/app/data/academic/RoomAcademicCache.kt#L125) önceki kayıtları okuyup yeni veriyi işlem içinde yazıyor. Yalnız not kontrolünde tam eşitleme zamanı değişmiyor. Resmî ortalama alınamadığında önceki değer korunuyor. Bu nedenle kullanıcıya son başarılı güncelleme zamanını göstermek önemli.
- [Devamsızlık hesabı](../app/src/main/java/com/obes/app/domain/academic/AttendanceCalculator.kt) izin verilen sürenin %75’i kullanıldığında uyarı, %90’ında kritik durum üretiyor. Örneğin 10 saatlik sınırda 8 saat devamsızlık 2 saat kalan hak ve uyarı demek. Limit aşımı veya OBS başarısızlık kaydı ayrıca değerlendiriliyor.
- [Not kontrolü](../app/src/main/java/com/obes/app/data/background/GradeSyncWorker.kt) varsayılan olarak kapalı. Kullanıcı 1, 3, 6 veya 12 saat seçebiliyor. WorkManager bağlantı olduğunda kontrolü planlıyor. Room karşılaştırmasında değişiklik varsa yerel bildirim üretiliyor. Kesin teslim saati garantisi yok. Oturum bittiğinde kod, koşullar sağlanırsa hesap için bir kez giriş bildirimi de gösterebiliyor. Bu davranış AGENTS.md’deki sessiz durma talebiyle gözden geçirilmeli.
- Akademik trafik üniversiteye gidiyor. [Güncelleme katmanı](../app/src/main/java/com/obes/app/data/update/) GitHub Releases kullanıyor. APK kurulum izni bu işlevle ilişkili. Proliz’de bulunan kamera, konum ve Bluetooth izinleri incelenen OBES release paketinde yok.

## Paket boyutu

| Yerel APK ölçümü | Proliz | OBES imzasız release |
|---|---:|---:|
| Toplam | 148,00 MiB | 2,63 MiB |
| Yerel kütüphaneler | 82,68 MiB | 0,06 MiB |
| Android kaynakları | 46,36 MiB | 0,34 MiB |
| Assets | 9,14 MiB | 0,02 MiB |
| DEX | 7,04 MiB | 1,65 MiB |
| Minimum / hedef Android API | 24 / 36 | 26 / 35 |

Her iki arşivde de dört işlemci mimarisi var. Proliz’de yerel kütüphaneler ve Android kaynakları birlikte yaklaşık 129 MiB tutuyor. Boyut farkını yalnızca React Native’e bağlamak doğru olmaz. Satırlar ZIP içindeki sıkıştırılmış boyutlar, toplamlar dosya boyutlarıdır. Mağaza indirmesi, RAM, pil veya açılış süresi ölçülmedi.

## OBES için önerilen sıra

| Öncelik | Öneri | Kabul ölçütü |
|---|---|---|
| 1 | Sınav takvimini programa ekle | Samsun OBS kaynağı doğrulanırsa ders, tarih, saat ve salonu hesap ve dönem bazında Room’a yaz. Eksik salonu boş göster. Tarihi değişen sınavı çoğaltma. Son eşitlenen takvim uçak modunda açılsın |
| 2 | Veri güncelliğini görünür kıl | Not kontrolü, tam eşitleme ve resmî ortalama için ayrı zaman göster. Süresi dolmuş oturumda eski verinin hangi tarihe ait olduğu anlaşılsın |
| 3 | Müfredat ve mezuniyet ilerlemesini değerlendir | Yalnızca OBS’nin açıkça bildirdiği zorunlu dersleri, kredi ve AKTS koşullarını kullan. Muafiyet veya eşdeğerlik belirsizse kesin mezuniyet sonucu verme |
| 4 | İkinci üniversiteyle profil yapısını dene | Farkları önce JSON profiline taşı. Sentetik HTML testleriyle aynı okuyucuların iki profilde çalıştığını doğrula |

Yoklama gönderme ve resmî belge işlemleri üniversite sisteminde kayıt oluşturabilir. Bunlar için kurumun desteklediği entegrasyon ve işlem sonucu doğrulaması gerekir. Mevcut kapsamda ilgili resmî ekrana yönlendirme daha uygun. Bu öneriler geliştirme planını değiştirmez.

## Kanıt ve sınırlar

- İncelenen dosya `proliz_inceleme/com.prolizyazilim.mobil/base.apk`. SHA-256 `8d7010982d21f11a0db24bdd1975c1e6e8f416a59da9714339f150251f8ba725`. OBES boyutları mevcut `app/build/outputs/apk/release/app-release-unsigned.apk` dosyasından alındı.
- Klonlanan REA 7.1.0, Git `22f1f934a7`. REA’nın Android inceleme kılavuzu ve `src/domain/javascript/hermesBytecode.ts` içindeki başlık denetimi kullanıldı. REA MCP/CLI bağlı değildi. Manifest Android SDK AAPT ile, arşiv ZIP araçlarıyla, Hermes v98 paketinin dize tablosu ve işlev aralıkları yerel Python koduyla incelendi. Tam kaynak kod geri çıkarılmadı.
- Aşağıdaki konumlar yalnızca bu APK’daki `assets/index.android.bundle` dosyası için geçerli. İşlev aralıklarında eşleşen dize referansları statik kanıttır. Çalışma sırasını veya sunucu yanıtını göstermez.

| Konum | Gözlem |
|---|---|
| İşlev 24262, başlangıç `0x5529d1` | Oturum, rol, yetkilendirme ve geçerlilik alanları |
| İşlev 27792, başlangıç `0x5b8786` | `isSuccess`, `ogrSinavNotlariList`, `groupBy` |
| İşlev 27795, başlangıç `0x5b8df1` | `isSuccess`, `ogrYoklamaList` |
| İşlev 27798, başlangıç `0x5b92e0` | `isSuccess`, `ogrMufredatDersleri` |
| İşlev 27916, başlangıç `0x5c51fc` | `sinavTakvim`, `ogrSinavTakvimi`, öğrenci ve öğretim elemanı rolleri |
| Dize 14035, 14194, 14356 | Fakülteye göre Bluetooth, QR ve şifre seçeneklerinin kapatılma metinleri |

İlk inceleme sırasında AGENTS.md cihaz erişimini `com.obes.app` ile sınırlandırıyordu. Bu aşamada telefonda açık Proliz oturumuna erişilmedi, canlı OBS trafiği incelenmedi. Kullanıcı hesabına özgü menüler, gerçek çevrimdışı kapsam ve bildirim gecikmeleri açık kalıyor. Uygulama kodu değiştirilmedi, yeni derleme veya cihaz testi yapılmadı.
