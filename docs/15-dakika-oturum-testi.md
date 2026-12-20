# OBES Test · Uygulama kapalıyken üç periyot

**Sonuç** — 20 Aralık 2026 tarihinde 12.17–13.06 arasında iki hesap da üç çalışmada OBS’den notları alabildi. Altı okumanın tamamı cihazdaki Room veritabanına kaydedildi. Yeniden giriş gerekmedi. OBES Test’te **15 dakika** ve **Notlar ve sınıf ortalamaları** seçili bırakıldı.

## Zaman çizelgesi

Saatler Türkiye saatiyle verilmiştir. Tablodaki zamanlar, her hesapta notların kaydedilmesinden hemen sonra üretilen teknik kaydın saatidir. Son sütun ikincil hesaptaki ardışık kayıtlar arasındaki süreyi en yakın saniyeye yuvarlar.

| Çalışma | Birincil hesap | İkincil hesap | Önceki kayıttan sonra |
|---|---:|---:|---:|
| Ayar değişikliği, ekran açık | 12:16:56 | 12:17:04 | Başlangıç |
| Kapalıyken 1 | 12:32:17 | 12:32:27 | 15 dk 23 sn |
| Kapalıyken 2 | 12:47:55 | 12:48:06 | 15 dk 39 sn |
| Kapalıyken 3 | 13:05:35 | 13:05:44 | 17 dk 38 sn |

Aralık 15 dakikaydı. Gözlenen en uzun süre, ayarlanan aralığı 2 dakika 38 saniye aştı. Bu ölçüme Android’in zamanlamasıyla birlikte isteklerin tamamlanma süresi de dahildir. Gecikmenin tek bir nedeni doğrulanmadı.

## Nasıl doğrulandı?

- Güncel kaynaklar derlendi ve ayrı `com.obes.app.debug` paketine kuruldu. Ayarlar ekranındaki 1 saatlik aralık 15 dakikaya indirildi. Başlangıçtaki çalışma üç periyoda dahil edilmedi.
- 12:17:25’te periyodik iş `ENQUEUED` durumundaydı. İki hesabın durumu `ACTIVE` idi. 12:17:29’da uygulama sürecinin kapandığı doğrulandı. Android’in zamanlanmış görev için arka plan sürecini yeniden başlatmasına izin verildi.
- Üç çalışma boyunca uygulama arayüzü açılmadı, elle yenileme veya tek seferlik iş tetiklenmedi. Yalnızca OBES Test paketinin `ObesSync` teknik kayıtları izlendi. [Eşitleme kodu](../app/src/main/java/com/obes/app/data/academic/AcademicSyncRepository.kt#L448) korumalı okumayı tamamlayıp veriyi kaydettikten sonra `GRADES_TRIGGER_SUMMARY` üretir. Bu kayıt her periyotta iki hesap için de geldi.
- Üçüncü çalışmadan sonra 13:06:39’da iki hesap hâlâ `ACTIVE` görünüyordu. Görev 15 dakikalık aralıkla yeniden sıradaydı ve sonraki planlı çalışmaya yaklaşık 14 dakika kalmıştı. İzleyici sonlandırıldı.

## Sınırlar

Birincil hesapta önceden eksik olan iki sınavın sınıf ortalaması her üç çalışmada da ayrıştırılamadı. Bu durum notların alınmasını engellemedi. `SESSION_EXPIRED` veya `COOKIE_MISSING` kaydı oluşmadı.

Deney, uygulama ekranı kapalıyken yaklaşık 49 dakika boyunca iki hesabın da yeniden giriş gerektirmeden veri alabildiğini gösteriyor. Kesintisiz ve süresiz oturum, sunucunun sonlandırdığı bir oturumun yeniden açılması, Android’de zorla durdurma veya uzun süreli pil tasarrufu koşulları bu deneyle doğrulanmadı.
