#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
repo=MMustafaAydemir/obes
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk-17}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export PATH="$JAVA_HOME/bin:$PATH"
tools="$ANDROID_HOME/build-tools/35.0.0"
commit=$(git rev-parse HEAD)
if [[ -n $(git status --porcelain) || $(git ls-remote origin refs/heads/main | cut -f1) != "$commit" ]]; then
    echo 'Çalışma dizini temiz olmalı ve HEAD GitHub main ile eşleşmeli.' >&2
    exit 1
fi
gh auth status --hostname github.com
./gradlew testDebugUnitTest assembleRelease
unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
info=$("$tools/aapt" dump badging "$unsigned" | sed -n '1p')
[[ "$info" == "package: name='com.obes.app' versionCode='5' versionName='1.4.0'"* ]] || { echo "Beklenmeyen paket veya sürüm" >&2; exit 1; }
read -r -e -p 'Yayın anahtar dosyasının tam yolu: ' keystore
[[ -f "$keystore" ]] || { echo 'Anahtar dosyası bulunamadı.' >&2; exit 1; }
read -r -p 'Anahtar adı (alias, tek anahtar varsa Enter): ' alias_name
options=(--ks "$keystore")
if [[ -n "$alias_name" ]]; then options+=(--ks-key-alias "$alias_name"); fi
out=$(mktemp -d "$PWD/app/build/release-XXXXXX")
apk=obes-v1.4.0-release.apk
"$tools/apksigner" sign "${options[@]}" --out "$out/$apk" "$unsigned"
cd "$out"
cert=$("$tools/apksigner" verify --print-certs "$apk" | awk '/^Signer #[0-9]+ certificate SHA-256 digest:/ {print $NF}')
if [[ "$cert" != d1ec16f531aae5139e6e3126c55f27d6e4bef07bd985a3f68ea9632f95d24a88 ]]; then
    echo 'İmza OBES v1.3.0 ile eşleşmiyor. Yükleme yapılmadı.' >&2
    exit 1
fi
sha256sum "$apk" > "$apk.sha256"
echo "$out/$apk"
gh release create v1.4.0 "$apk" "$apk.sha256" --repo "$repo" --target "$commit" \
    --title "OBES v1.4.0" --notes "Bölüm sınav takvimi ve hatırlatıcılar, üç sekmeli duyurular, otomatik sınıf ortalamaları, ayrıntılı not bildirimleri ve 15 dakikadan başlayan arka plan eşitlemesi. Geçerli OBS oturumlarının yeniden kullanımı iyileştirildi."
