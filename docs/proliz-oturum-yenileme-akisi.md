# Proliz Mobil oturum yenilemesi ve OBES için entegrasyon kararı

20 Aralık 2026 · Proliz Mobil 3.6.0 (30060) · [Önceki inceleme](proliz-oturum-ve-veri-modelleri.md)

**Uygulama güncellemesi** · İnceleme sonrasında [SessionChecks](../app/src/main/java/com/obes/app/data/session/SessionChecks.kt) ve [AcademicSyncRepository](../app/src/main/java/com/obes/app/data/academic/AcademicSyncRepository.kt) ile hesap başına ortak doğrulama ve alt sayfa hatasında tek seferlik yeniden okuma eklendi. Devam eden kontrolün kimliği çıkışta, yeni girişte ve önbellek temizliğinde geçersiz kılınıyor. [Telefon testi ve sınırlar](arka-plan-not-test-raporu.md#hesap-başına-ortak-oturum-kontrolü).

**Proliz, incelenen mobil istek yolunda süreyi istek gönderilmeden önce denetliyor.** Süre geçmişse bir istek yenilemeyi başlatıyor. Aynı istemcide o sırada gelen ve yenileme gerektiren diğer istekler sonucu bekliyor. OBES bu koordinasyonu hesap bazında uygulayabilir. Ancak Samsun OBS web oturumunda aynı yetkiyi verecek bir yenileme işlemi doğrulanmadı.

## Önceki incelemeye göre yeni bulgular

Önceki incelemede alan adları ve çağrı izleri bulunmuştu. Bu kez çağrıyı çevreleyen koşullu dallar, asenkron dönüşler, hata yolları ve bekleyenlerin nasıl uyandırıldığı incelendi. Aşağıdaki sıra APK’deki statik denetim akışından çıkarıldı. Telefonda gerçek yenileme trafiği kaydedilmedi.

| Adım | Kodda gözlenen davranış | Kanıt |
|---|---|---|
| İstek hazırlığı | İstemci, kayıtlı uygulama durumunun yüklenmesini bekliyor. Üniversite ve kullanıcı bilgilerini bundan sonra okuyor. | 1607, 17633 ve 24262. Son işlevde +2343, ardından +1756 ve +801 |
| Süre denetimi | Kullanıcının erişim değeri yoksa bu yenileme dalı atlanıyor. Değer varsa geçerli zamanın `ValidTo` sonrasına düşüp düşmediği `isAfter` ile sınanıyor. Bu karşılaştırmada erken yenileme payı görünmüyor. | 24262, +801–939 |
| İlk istek | Zaman geçmişse ortak bir bayrağa bakılıyor. Bayrak boşsa işaretleniyor ve `authentication.refreshToken` çağrısının sonucu bekleniyor. | 24262, +1592–1669 |
| Eşzamanlı istek | Bayrak doluysa yeni bir yenileme başlatılmadan bekleyenin geri çağrısı listeye ekleniyor. | 1607, +221–249 ve 24262, +1671–1726. Yardımcı işlevler 27185 ve 27984 |
| Başarılı dönüş | Mevcut kullanıcı kopyasında `Token` güncelleniyor. `changeUser` ile durum kaydediliyor. Bekleyenlere sonuç iletilip liste boşaltılıyor. İstek, ortak durumdaki güncel değeri yeniden okuyor. | 24262, +239–383, +525–541 ve +945–1073. Yardımcı işlevler 8448 ve 17632 |
| Yenileme hatası | Yakalanan hata yolunda `changeUser(null)` çağrısı, bekleyenlere başarısızlık iletimi ve ortak bayrağın temizlenmesi görülüyor. Başarısızlık alan bekleyen isteğin iptal ve ret dalı var. | 24262, +432–541, +546–674 ve +2517–2556 |
| Sunucu 401 döndürürse | İncelenen yanıt işleyicisi izlenen isteği iptal edip kaydını kaldırıyor ve durum bilgisinden bir sonuç üretiyor. Bu dalda ikinci bir yenileme veya otomatik tekrar çağrısı görünmüyor. | 1607, 17635 ve 24263, +173–184 ve +509–631 |

İşlev numaraları bu pakete özgüdür. `+` işareti işlev başlangıcına göre bayt konumunu belirtir. Asenkron durumlar nedeniyle dosyadaki fiziksel sıra çalışma sırasından farklıdır.

### Bu kanıtın sınırları

- İstek zaman aşımı alanına atanan 180.000 ms değeri, erişim süresini veya yenileme aralığını göstermez. Erişim süresinin uzunluğu bu koddan hesaplanamaz.
- Bu işleyici bir istek geldiğinde çalışıyor. Uygulama kapalıyken belirli aralıklarla oturum uzatan bir hizmetin varlığı bu bulgudan çıkarılamaz.
- `refreshToken` burada işlem adıdır. Bağımsız, uzun ömürlü bir yenileme anahtarı bulunduğu veya standart OAuth kullanıldığı doğrulanmadı. İstemcinin elde ettiği yetkinin bağımsız uygulamalara açık olduğu da doğrulanmadı.
- Bayrak ve bekleme listesi incelenen istemci örneğinde ortak. Proliz’in aynı anda iki ayrı öğrenci hesabını nasıl yönettiği ve sunucunun hangi hata koşullarında hangi sonucu verdiği bu incelemenin dışında.

## OBES’te karşılığı

| Konu | Mevcut uygulama | Önerilen karar |
|---|---|---|
| Oturumun geçerliliği | [Samsun profili](../app/src/main/assets/profiles/samsun-universitesi.json) oturum çerezi kullanıyor. [Çerez deposu](../app/src/main/java/com/obes/app/data/session/ObsCookieStore.kt) çerezin varlığını, [korumalı sayfa kontrolü](../app/src/main/java/com/obes/app/data/academic/ProlizAcademicSources.kt#L105) sunucunun mevcut erişimi kabul edip etmediğini kontrol ediyor. | Çerezin cihazda bulunmasını sunucu geçerliliği sayma. İstemcide tahminî bir oturum süresi belirleme. |
| Eşzamanlılık | [AcademicSyncRepository](../app/src/main/java/com/obes/app/data/academic/AcademicSyncRepository.kt#L105) hesap başına bir kilit tutuyor. Bazı işlemler kilidi bekliyor, bazıları `InProgress` dönüyor. Seri çalıştırma, aynı sonucun paylaşılmasını garanti etmiyor. | Aynı hesaba ait ve aynı anda süren **oturum kontrolü** için tek sonucu paylaş. Not, duyuru ve sınav isteklerinin sonuçları ayrı kalsın. İki hesabı tek bir global bayrağa bağlama. |
| Oturum sonu | [SessionExpiryInterceptor](../app/src/main/java/com/obes/app/data/remote/SessionExpiryInterceptor.kt) giriş yönlendirmesini veya giriş formunu tanıyor. [GradeSyncWorker](../app/src/main/java/com/obes/app/data/background/GradeSyncWorker.kt#L65) etkin olmayan hesabı atlıyor. | Gerçek sunucu reddinde o hesap için arka plan okumalarını durdur. Diğer hesabı ve Room verilerini koru. Ağ hatasını oturum reddinden ayrı tut. |
| Kullanıcı geri dönünce | [ObesViewModel](../app/src/main/java/com/obes/app/ui/ObesViewModel.kt#L794) daha önce geçersiz işaretlenen oturumu kontrol edebiliyor. Erişim geçerliyse bekleyen okumaya dönüyor. | Mevcut sessiz doğrulamayı koru. Yeni giriş gerekirse OBS veya [resmî e-Devlet OBS hizmeti](https://www.turkiye.gov.tr/samsun-unicersitesi-obs-7873) seçilebilir. e-Devlet kendi kimlik doğrulamasını gerektirir. |

### Uygulama tasarımı

1. **Bugünkü web erişimiyle** aynı hesap ve oturum nesli için bekleyen kontrolü `data/session` katmanında paylaşmak mümkün. Hesabın yerel kimliğini ve oturum değiştikçe artan bir sayacı anahtar olarak kullan. İlk çağrı korumalı okumayı yapar. Diğerleri aynı sonucu bekler. Hesap değişimi veya çıkıştan sonra eski bir yanıtın yeni oturumu etkinleştirmesine izin verme.
2. **Kilit sınırını koru.** [Mevcut doğrulama](../app/src/main/java/com/obes/app/data/academic/AcademicSyncRepository.kt#L129) hesap kilidini zaten alıyor. Paylaşılan işi kilidi almadan önce belirle. Ağ sonucunu beklerken iş listesinin kilidini tutma. Aynı hesap kilidini tutan bir işlemden yeniden o kilidi isteyen bir çağrı başlatma. Tek bir bekleyenin iptali diğerlerini etkilemesin.
3. **Sonucu açıkça ayır.** Geçerli oturumla yalnızca istenen okumaya devam et. Geçici ağ hatasında önbelleği koru. Kimlik doğrulaması gerekiyorsa arka plan görevini sessizce sonlandır. Kullanıcı etkileşimi yalnızca ön planda başlasın. Bu değişiklik gereksiz eşzamanlı kontrolleri azaltır. Sunucunun sonlandırdığı oturumu geri getirmez.
4. **Yetkili mobil entegrasyon sağlanırsa** kimlik sağlayıcının desteklediği yenileme işlemini aynı koordinasyon katmanına ekle. Üniversiteden OBES için istemci yetkisi, izin verilen veri kapsamları, süre ve iptal kuralları, test hesabı ve erişim türü istenmeli. Mobil yetki yalnız mobil veri servisinde geçiyorsa OBES’in [veri kaynağı](../app/src/main/java/com/obes/app/data/academic/AcademicSyncRepository.kt#L72) için ayrı bir sağlayıcı gerekir. WebForms okumalarının devamı için kurumun ayrıca desteklediği bir web oturumu geçişi gerekir.

Proliz hesabını veya cihazdaki Proliz oturumunu OBES’e taşımak bu tasarımın parçası değildir. Yeni yetkilendirme olmadan [NativeSessionRenewal](../app/src/main/java/com/obes/app/data/session/NativeSessionRenewal.kt) üzerinden yapılan yeni OBS girişinde güvenlik kodunu kullanıcı girer.

### Önerilen kabul testleri

- Aynı hesabın çakışan iki oturum kontrolü tek ağ işlemi yapmalı. İki ayrı hesap birbirinin sonucunu kullanmamalı.
- Doğrulama sırasında çıkış veya hesap değişimi olursa geç gelen sonuç atılmalı. Bir bekleyen iptal edildiğinde diğer bekleyen tamamlanabilmeli.
- Çevrimdışı cihazda giriş ekranı açılmamalı. Sunucu reddi durumunda veriler korunmalı ve sınırsız deneme yapılmamalı.
- Sessiz yenileme ancak eski yetkinin sunucuda sona erdiği, sağlayıcının yeni yetki verdiği ve korumalı bir okumanın kullanıcı etkileşimsiz tamamlandığı ayrı bir deneyle kabul edilmeli. [Mevcut telefon deneyi](arka-plan-not-test-raporu.md) yerel durumun eskimesini sınadı.

## Yöntem ve doğrulama

- Yerel `proliz_inceleme/com.prolizyazilim.mobil/base.apk` dosyasının SHA-256 özeti `8d7010982d21f11a0db24bdd1975c1e6e8f416a59da9714339f150251f8ba725`. Paket ve sürüm AAPT ile doğrulandı.
- REA `22f1f934a7` sürümündeki [Hermes başlık denetimi](../proliz_inceleme/rea/src/domain/javascript/hermesBytecode.ts) doğrudan çalıştırıldı. `assets/index.android.bundle` 7.170.652 bayt, Hermes v98 ve 28.366 işlev kaydı içeriyor. [REA kapsam testi](../proliz_inceleme/rea/tests/boundary/filesystem/javascriptHermesBytecodeCoverage.test.ts) bu biçimde işlev çözümlemesinin eksik kaldığını belirtiyor.
- Yerel tamamlayıcı çözümleme için geçici dizinde `hermes-dec 0.1.5` kullanıldı. Araç v98 için destek uyarısı verdi. Bu nedenle işlev boyutları, atlama hedefleri ve hata tabloları ayrıca incelendi. İstek işleyicisinde 612 komut, 54 doğrudan dal, 10 durum hedefi ve 20 hata bölgesi kontrol edildi. Yanıt işleyicisinde 189 komut, 37 doğrudan dal ve 5 hata bölgesi kontrol edildi. Tüm hedefler komut sınırlarına, hata bölgeleri ilgili yakalama komutlarına denk geldi.
- Bu çalışma yerel APK’nin salt okunur incelemesidir. Uygulama çalıştırılmadı, telefondaki hesaplara ve tarayıcı oturumuna erişilmedi. Özel servis çağrısı yapılmadı. OBES çalışma kodu değiştirilmedi.
