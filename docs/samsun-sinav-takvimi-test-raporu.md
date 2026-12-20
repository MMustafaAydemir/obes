# Samsun Üniversitesi sınav takvimi cihaz testi

**18 Aralık 2026 · 2026–2027 Güz · POCO X3 NFC · Android 17**

OBES Test (`com.obes.app.debug`) 40 programın kullandığı 27 siteyi taradı. **23 sitede 32 program için** en az bir dersin sınav tarihi ve saati okundu. Aynı MYO adresini paylaşan programlar site sayısında bir kez sayıldı. Bir satırın doğrulanması o programın tüm sınavlarının eksiksiz okunduğunu göstermez.

| Sonuç | Program sayısı |
| --- | ---: |
| Örnek sınav okundu, okuyucu eksik belge uyarısı vermedi | 27 |
| Örnek sınav okundu, takvimin bir bölümü doğrulanamadı | 5 |
| Taranan kaynakta güncel duyuru bulunamadı | 4 |
| Ortak MYO sitesinde programa özgü örnek sınanmadı | 4 |

**Kısmi** işareti Coğrafya, Endüstri Mühendisliği, Türk Dili ve Edebiyatı, Havacılık ve Uzay Mühendisliği ve Biyomedikal Mühendisliğinde görüldü. Bu programların örnek final saati okundu. Okuyucu en az bir kaynağı veya eşleşmeyi doğrulayamadı. Test çıktısı hangi belgenin soruna yol açtığını ayırmıyor.

## Yöntem

Uygulamanın gerçek takvim okuyucusu, herkese açık duyuru ve belgeleri telefondan aldı. Sınama için yerel ders listeleri oluşturuldu. Bölüm eşleştirmeleri ve sonuçlar öğrenci hesabına yazılmadı. Tablo yalnızca herkese açık programlardan seçilen örnekleri içerir. Kavak MYO satırları vize, diğer başarılı satırlar final sınavlarını gösterir. Saatler Türkiye saatidir. Bağlantılar resmî duyurulara veya bölüm arşivlerine gider. Bölüm sonradan değişiklik yapabilir.

| Bölüm veya program | Kaynak | Cihazda okunan örnek veya durum |
| --- | --- | --- |
| [Teknik Bilimler MYO · Arka-Yüz Yazılım Geliştirme](https://teknikbilimlermyo.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-ve-butunleme-sinav-takvimi/) | PDF | AYG255 · 28.12.2026 10:00 |
| [Biyomedikal Mühendisliği](https://biyomedikalmuhendisligi.samsun.edu.tr/2026-2027-guz-yariyili-final-sinav-takvimi/) | Google Sheets | BMM461 · 28.12.2026 09:30 · **Kısmi** |
| [Kavak MYO · Coğrafi Bilgi Sistemleri](https://kavakmyo.samsun.edu.tr/2026-2027-guz-donemi-ara-sinav-programlari/) | PDF | Arazi Yönetimi ve Coğrafi Bilgi Sistemleri · 09.11.2026 09:30 |
| [Coğrafya](https://cografya.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-lisans-final-sinav-takvimi/) | PDF | COG101 · 30.12.2026 14:00 · **Kısmi** |
| [Denizcilik İşletmeleri Yönetimi](https://denizcilikisletmeleri.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-sinav-programi/) | PDF | DİY105 · 05.01.2027 14:00 |
| [Ekonomi ve Finans](https://ekonomivefinans.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-sinav-programi/) | PDF | EF107 · 30.12.2026 10:00 |
| [Kavak MYO · Elektrik](https://kavakmyo.samsun.edu.tr/2026-2027-guz-donemi-ara-sinav-programlari/) | PDF | ATI101 · 07.11.2026 10:00<br>ELK211 · 10.11.2026 11:00 |
| [Elektrik – Elektronik Mühendisliği](https://elektrikelektronikmuhendisligi.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-sinavi-takvimi/) | PDF | OMAT101 · 28.12.2026 15:00 |
| [Endüstri Mühendisliği](https://endustrimuhendisligi.samsun.edu.tr/2026-2027-guz-donemi-lisans-final-programi/) | PDF | ENM303 · 28.12.2026 10:45 · **Kısmi** |
| [Felsefe](https://felsefe.samsun.edu.tr/k/duyurular/) | — | Döneme uygun duyuru bulunamadı. |
| [Kavak MYO · Gaz ve Tesisatı Teknolojisi](https://kavakmyo.samsun.edu.tr/2026-2027-guz-donemi-ara-sinav-programlari/) | PDF | Ortak MYO kaynağı tarandı. Bu program için ayrı ders sınanmadı. |
| [Kavak MYO · Harita ve Kadastro](https://kavakmyo.samsun.edu.tr/2026-2027-guz-donemi-ara-sinav-programlari/) | PDF | Arazi Yönetimi · 09.11.2026 09:30 |
| [Havacılık ve Uzay Mühendisliği](https://hum.samsun.edu.tr/hum-2026-2027-guz-donemi-final-sinav-takvimi/) | HTML | HUM381 · 28.12.2026 11:15 · **Kısmi** |
| [Makine Mühendisliği](https://makinemuhendisligi.samsun.edu.tr/2026-2027-guz-donemi-final-programlari/) | Google Sheets | MKM101 · 05.01.2027 15:00 |
| [Teknik Bilimler MYO · Makine Resim ve Konstrüksiyonu](https://teknikbilimlermyo.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-ve-butunleme-sinav-takvimi/) | PDF | MRK107 · 28.12.2026 10:00 |
| [Kavak MYO · Mimari Restorasyon](https://kavakmyo.samsun.edu.tr/2026-2027-guz-donemi-ara-sinav-programlari/) | PDF | İnce Yapı I · 09.11.2026 09:30 |
| [Mimarlık](https://mtf.samsun.edu.tr/sinav-programlari/) | — | Döneme uygun duyuru bulunamadı. |
| [Psikoloji](https://psikoloji.samsun.edu.tr/2026-2027-guz-donemi-final-sinavlari-programi/) | PDF | PSİ103 · 29.12.2026 14:30 |
| [Teknik Bilimler MYO · Raylı Sistemler Makine Teknolojisi](https://teknikbilimlermyo.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-ve-butunleme-sinav-takvimi/) | PDF | Ortak MYO kaynağı tarandı. Bu program için ayrı ders sınanmadı. |
| [Sağlık Yönetimi](https://saglikyonetimi.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-yariyili-final-sinav-programi/) | PDF | SYÖ115 · 30.12.2026 11:00 |
| [Teknik Bilimler MYO · Sivil Havacılık Kabin Hizmetleri](https://teknikbilimlermyo.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-ve-butunleme-sinav-takvimi/) | PDF | KHZ109 · 30.12.2026 09:00 |
| [Siyaset Bilimi ve Kamu Yönetimi](https://siyasetbilimi.samsun.edu.tr/2026-2027-guz-donemi-final-sinavlari-takvimi/) | PDF | SBK111 · 29.12.2026 10:00 |
| [Sosyoloji](https://sosyoloji.samsun.edu.tr/26-27-guz-donemi-sosyoloji-bolumu-final-sinavlari-programi/) | PDF | SOS109 · 28.12.2026 15:15 |
| [Tarih](https://tarih.samsun.edu.tr/2026-2027-guz-donemi-final-sinav-programi/) | PDF | TRH101 · 05.01.2027 15:00 |
| [Türk Dili ve Edebiyatı](https://tde.samsun.edu.tr/2026-2027-guz-donemi-final-sinav-programi/) | PDF | YDİ101 · 28.12.2026 13:15 · **Kısmi** |
| [Tıp](https://tip.samsun.edu.tr/k/duyurular/) | — | Döneme uygun duyuru bulunamadı. |
| [Uluslararası Ticaret ve İşletmecilik](https://uti.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-sinav-programi/) | PDF | UTİB107 · 30.12.2026 15:00 |
| [Uçak Bakım ve Onarım](https://ucakbakimveonarim.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-yariyili-donem-sonu-sinavlari/) | Excel | UB107 · 05.01.2027 09:00 |
| [Teknik Bilimler MYO · Uçak Teknolojisi](https://teknikbilimlermyo.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-ve-butunleme-sinav-takvimi/) | PDF | Ortak MYO kaynağı tarandı. Bu program için ayrı ders sınanmadı. |
| [Teknik Bilimler MYO · Uçuş Harekat Yöneticiliği](https://teknikbilimlermyo.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-ve-butunleme-sinav-takvimi/) | PDF | Ortak MYO kaynağı tarandı. Bu program için ayrı ders sınanmadı. |
| [Yapay Zeka ve Veri Mühendisliği](https://yapayzekamuhendisligi.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-ve-butunleme-sinavi-takvimi/) | PDF | YZVM103 · 29.12.2026 11:00 |
| [Kavak MYO · Yapı Denetimi](https://kavakmyo.samsun.edu.tr/2026-2027-guz-donemi-ara-sinav-programlari/) | PDF | YDP205 · 09.11.2026 09:30 |
| [Yazılım Mühendisliği](https://yazilimmuhendisligi.samsun.edu.tr/2026-2027-guz-donemi-final-sinav-takvimi/) | Excel | YZM105 · 29.12.2026 09:30 |
| [Teknik Bilimler MYO · Ön-Yüz Yazılım Geliştirme](https://teknikbilimlermyo.samsun.edu.tr/2026-2027-egitim-ogretim-yili-guz-donemi-final-ve-butunleme-sinav-takvimi/) | PDF | OYG257 · 06.01.2027 10:00 |
| [İklim Bilimi ve Meteoroloji Mühendisliği](https://meteoroloji.samsun.edu.tr/ibmm-2026-2027-egitim-ogretim-yili-guz-donemi-final-sinav-takvimi/) | PDF | MET321 · 28.12.2026 09:00 |
| [İlahiyat](https://ilahiyat.samsun.edu.tr/k/duyurular-haberler/) | — | Döneme uygun duyuru bulunamadı. |
| [İletişim Tasarımı ve Yönetimi](https://iletisimtasarim.samsun.edu.tr/2026-2027-guz-donemi-finalbutunleme-sinav-programi/) | PDF | İTY102 · 29.12.2026 11:00 |
| [İngilizce Mütercim ve Tercümanlık](https://mutercim-tercumanlik.samsun.edu.tr/2026-2027-guz-donemi-final-ve-butunleme-sinav-programi/) | Google Docs | ATİ101 · 02.01.2027 10:00 |
| [Kavak MYO · İnşaat Teknolojisi](https://kavakmyo.samsun.edu.tr/2026-2027-guz-donemi-ara-sinav-programlari/) | PDF | İTP253 · 09.11.2026 09:30 |
| [Kavak MYO · İş Makineleri Operatörlüğü](https://kavakmyo.samsun.edu.tr/2026-2027-guz-donemi-ara-sinav-programlari/) | PDF | Motor Teknolojisi · 09.11.2026 11:45 |

## Özel kontroller

- Yapay Zekâ ve Veri Mühendisliğinde şube sütunu bulunmasına rağmen YZVM103 satırının şubesi boştu. Tek eşleşen ders için 29 Aralık saat 11.00 okundu. Birden fazla aday olduğunda satırın dışlanması sentetik testle doğrulandı.
- Kavak MYO belgelerinde birleştirilmiş tarih hücreleri ve paralel ders sütunları sınandı. Ders kodu olmayan örnekler ders adıyla eşleştirildi. Ödev olarak belirtilen ELK203 sınav listesine alınmadı.
- Uçak Bakım ve Onarım çizelgesinde tarih sütun başlığından, saat satır başından alındı. Yazılım Mühendisliğinde dosya adındaki dönem ile duyuru başlığı çeliştiğinde duyuru ve tarihler esas alındı.
- Tıp, Felsefe, İlahiyat ve Mimarlık için taranan arşivlerde geçerli dönem sınav duyurusu bulunamadı. Bu sonuç başka bir kanalda takvim yayımlanmadığını göstermez. Mimarlığın sınav sayfası programın açıklanacağını bildiriyordu.

## Açık hesapla ekran kontrolü

Yazılım Mühendisliği seçili hesapta Program → Sınavlar açıldı. Yan panel bağlantılarının belge sanılması düzeltildi. Manuel yenilemeyle son başarılı eşitleme zamanı ilerledi ve kısmi okuma uyarısı kalktı. Uygulama tekrar açıldığında aynı bölüm, eşitleme zamanı, yaklaşan sınavlar, süre ve derslik bilgileri korundu. Hatırlatma ayarı değiştirilmedi.

## Uygulama içi filtreler

Telefonda Tümü, Vize, Final, Bütünleme ve Mazeret seçenekleri denendi. Her seçimden sonra OBES Test ön planda kaldı ve son eşitleme saati değişmedi. Dört sınav türünün her birinden bir kartın ders kodu, tarihi ve saati Yazılım Mühendisliğinin yayımladığı Excel belgeleriyle eşleşti. Geçmiş ve yaklaşan sınavlar ayrı başlıklarda gösterildi.

## Teknik doğrulama

- 168 çevrimdışı birim testi geçti. Debug APK derlendi, release Kotlin derlemesi tamamlandı. Git boşluk kontrolü geçti.
- Hesap ayrımı, süresi dolmuş oturum, eski kayıtların korunması, ders bırakma ve son başarılı eşitleme zamanı sentetik testlerle sınandı.
- Otomatik PDF okuma, metin erişimi sağlayan Android sürümlerinde çalışır. Görüntü tabanlı PDF, belirsiz şube veya çelişkili zaman bilgisi için resmî duyuru esas alınmalıdır.
- Bir dersin takvimde görünmesi mazeret veya bütünleme sınavına girme hakkını doğrulamaz. Bildirim teslimi ve ikinci bir gerçek hesabın oturum akışı bu testin kapsamı dışındadır.
