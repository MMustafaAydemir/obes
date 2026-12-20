# Arka planda not ve sınıf ortalaması kontrolü

20 Aralık 2026 tarihinde fiziksel Android telefonda ayrı OBES Test paketiyle yapılan doğrulama.

| Kontrol | Sonuç |
| --- | --- |
| Bildirim izni ve zamanlama | İzin açık. Saatlik periyodik görev testten önce ve sonra sıradaydı. |
| WorkManager ile doğrudan başlatılan kontrol | İki hesapta not sorgusu tamamlandı. İş durumu `SUCCEEDED`. |
| Uygulama işlemi kapalıyken gecikmeli kontrol | 30 saniye gecikmeli tek seferlik iş kaydedildi. Test süreci sonlandıktan sonra Android yeni bir süreç başlattı. İki hesapta sorgu tamamlandı. İş durumu `SUCCEEDED`. |
| Eksik ortalamalar | OBS istatistikleri yeniden sorgulandı. Karşılığı bulunmayan sınavlara başka sınavların ortalaması yazılmadı. |
| Önbellekte eksik değer deneyi | Ayrı bir denemede, yalnızca bellekte tutulan Room kopyasında bir ortalama boş bırakıldı. Canlı OBS ve `GRADE_CHECK` akışı aynı değeri geri getirdi. |
| Otomatik testler | 184 test geçti. Bunların 7'si arka plan not kontrolüyle ilgiliydi. |

## Kapsam ve sınırlar

- Gecikmeli iş, saatlik işle aynı `GradeSyncWorker` sınıfını ve ağ koşulunu kullandı. Tam saatlik döngü ve Android'in uzun süreli pil tasarrufu koşulları gözlenmedi.
- Canlı OBS hesabında yeni not beklenmedi. Bildirim teslimi aşağıdaki ayrı simülasyonla kontrol edildi.
- Arka plan kontrolü eksik ortalamaları ve kişisel puanı değişen sınavları sorgular. Yalnızca sınıf ortalaması değişmişse güncel dönem için manuel yenileme gerekir.
- USB test akışları yalnızca debug sürümünde bulunur. `grade-status` mevcut durumu okur, `grade-work` doğrudan çalışmayı, `grade-delayed` gecikmeli çalışmayı, `grade-probe` ise bellekteki kopyayı sınar.

## Yeni not bildirimi

`grade-notification` testinde bellekteki geçici Room veritabanına önce sınıf ortalaması olmayan 80 puanlık bir vize, ardından sınıf ortalaması 68,75 olan 92 puanlık bir final eklendi. Gerçek not kontrolü ve bildirim kodu çalıştı. Android ilk bildirimi kaydetti, ardından aynı hesap için final bildirimiyle güncelledi. Üçüncü kontrolde not değişmedi ve bildirim zamanı aynı kaldı.

Bildirim metinleri birim testleriyle, teslim ve tekrarlama davranışı OBES Test’in kendi bildirim kimliği ve gönderim zamanı üzerinden doğrulandı. Telefonun bildirim paneli, ses, titreşim ve açılır pencere kontrol edilmedi.

## Zamanlanmış ve elle eşitleme

20 Aralık 2026 tarihinde güncel `com.obes.app.debug` paketi mevcut hesaplar korunarak telefona kuruldu. Deneme sonunda önceki **1 saat** ve **Notlar ve sınıf ortalamaları** tercihleri geri yüklendi.

| Deneme | Gözlem |
| --- | --- |
| Periyodik görev | Önceki çalışmadan 15 dakikadan fazla süre geçmişken aralık 1 saatten 15 dakikaya indirildi. Elle eşitlemeye dokunulmadan iki hesabın da not sorgusu çalıştı. WorkManager sonraki çalışmayı 888 saniye sonrası için sıraya aldı. |
| Tüm akademik veriler | Ayarlardan kapsam değiştirildi. Aynı işçi tek seferlik WorkManager isteğiyle çalıştırıldı. Her iki hesapta AGNO ve not sorguları kaydedildi. İş sonucu `SUCCEEDED` oldu. İki oturum da etkin kaldı. |
| Şimdi eşitle | Arka plan kapsamı tekrar yalnız notlar olarak seçildi. Elle eşitleme seçili hesapta tam sorgu yaptı. Altı sınavın ortalamaları kaydedildi ve “Veriler güncellendi” mesajı görüldü. |
| Eski oturum uyarısı | `session-probe` denemesinde geçici Room kopyası `EXPIRED` olarak işaretlendi. Kayıtlı oturumla korumalı not sayfası okundu. Tam sorgu başarılı oldu, kopya `ACTIVE` durumuna geçti. Gerçek önbelleğin oturum durumu ve sınav sayıları değişmedi. |
| Derleme ve çevrimdışı denetimler | 193 test geçti. Debug APK ve release Kotlin derlemeleri başarılı. Bildirim izni olmadan eşitleme, ağ hatası, eksik çerez, sunucu reddi ve tekrarlı girişe karşı koruma birim testlerinde sınandı. |

Birincil hesapta iki sınavın ortalaması yine alınamadı. Uzun süreli pil tasarrufu ve arka arkaya birden çok 15 dakikalık çevrim izlenmedi. Gerçek oturum sunucuda sonlandırılmadı. OBES, OBS’nin hâlâ kabul ettiği oturumu doğrulayabiliyor. Sunucu yeni giriş istediğinde mevcut web akışında güvenlik kodu gerekiyor. [Proliz oturum incelemesi](proliz-oturum-ve-veri-modelleri.md) mobil istemcideki yenileme izlerini ve web oturumunun sınırlarını açıklıyor.

## Oturum yenileme yöntemi seçimi

20 Aralık 2026 tarihli ikinci derlemede 196 test geçti. Debug APK ve release Kotlin derlemeleri başarıyla tamamlandı. Telefonda `session-method` denemesiyle örnek oturum için iki giriş seçeneği doğrulandı. Güvenlik görseli açılmadı ve e-Devlet düğmesi beklenen seçimi iletti. Bu deneme sağlayıcıyı açmadan sona erdi. İki gerçek hesabın yerel oturum durumu etkin kaldı ve saatlik not kontrolü sıradaydı.

[Samsun Üniversitesi’nin e-Devlet hizmeti](https://www.turkiye.gov.tr/samsun-unicersitesi-obs-7873) etkileşimli kimlik doğrulaması gerektiriyor. Gerçek bir e-Devlet hesabıyla giriş, OBS’ye dönüş ve yeni oturumun aktarılması telefonda denenmedi. Sunucuda geçerliliğini yitirmiş bir oturumun kullanıcı müdahalesi olmadan yenilenmesi için mevcut OBS erişiminde doğrulanmış bir yöntem bulunamadı.

## Hesap başına ortak oturum kontrolü

20 Aralık 2026 güncellemesinde son debug APK, bağlı telefondaki OBES Test paketine kuruldu. 202 çevrimdışı test geçti. Release Kotlin derlemesi ve debug APK derlemesi başarılı oldu.

| Deneme | Ortam | Sonuç |
|---|---|---|
| Eşzamanlı erişim | Telefonda geçici Room kopyası ve canlı OBS | Yerel durum süresi geçmiş olarak işaretlendi. Beş kontrol başlatıldı ve ilk bekleyen iptal edildi. Diğer dört bekleyen tek bir korumalı erişim kontrolüyle olumlu yanıt aldı. Bekleyen tam eşitleme tamamlandı. Üretim önbelleğindeki oturum durumları ve sayılar değişmedi. |
| Alt sayfa oturum hatası | Telefonda geçici Room ve sentetik yanıt | İlk okumada hata, doğrulamada başarı ve yeniden okumada başarı üretildi. Toplam iki okuma ve bir kontrol gerçekleşti. |
| Erişimin gerçekten reddedilmesi | Telefonda geçici Room ve sentetik yanıt | Denetim başarısız olduğunda tekrar okuma yapılmadı. Sonraki arka plan denemesi de veri kaynağına ulaşmadı. Oturum durumu `EXPIRED` oldu. Ders sayısı korundu. |
| WorkManager üzerinden normal çalışma | Telefon, canlı OBS ve uygulamanın gerçek önbelleği | Tek seferlik çalıştırılan iş `SUCCEEDED` sonucunu verdi. İki hesap etkin kaldı. Birincil hesaptaki iki eksik ortalama değişmedi. Saatlik not kontrolü tercihi korundu. |
| Ayarlardan Şimdi eşitle | Telefonda normal uygulama arayüzü ve canlı OBS | İşlem başladı, ardından “Veriler güncellendi” mesajı göründü. Giriş istenmedi. |
| İptal ve hesap ayrımı | Çevrimdışı birim testleri | Bekleyenin iptali, hesapların bağımsız çalışması, çıkıştan sonra geç gelen yanıt, ortak ağ hatasının ardından yeni deneme, korumalı sayfanın kesin reddi ve ikinci hatada durma denetlendi. |

Tek doğrulama sayısı veri kaynağının `hasProtectedAccess` çağrılarını ölçer. OBS içindeki yönlendirmeleri ayrı HTTP istekleri olarak saymaz. Telefonun gerçek oturumları sunucuda sonlandırılmadı. Yeni bir yetki üretme veya gerçek e-Devlet girişi denenmedi.
