#!/usr/bin/env bash
# Publica el motor (extractor) firmado en la versión «motor» de GitHub, de donde lo descargan los teléfonos.
# Requiere: ALFA_KS_PASS, GH_TOKEN. Usa motor/build/motor/{motor.jar,motor-version.txt}.
set -euo pipefail
DIR=motor/build/motor
VER=$(cat "$DIR/motor-version.txt")
openssl enc -d -aes-256-cbc -pbkdf2 -in config/motor-key.pem.enc -out "$RUNNER_TEMP/motor-key.pem" -pass env:ALFA_KS_PASS
SHA=$(sha256sum "$DIR/motor.jar" | cut -d' ' -f1)
FIRMA=$(openssl dgst -sha256 -sign "$RUNNER_TEMP/motor-key.pem" "$DIR/motor.jar" | base64 -w0)
rm -f "$RUNNER_TEMP/motor-key.pem"
jq -n --arg v "$VER" --arg s "$SHA" --arg f "$FIRMA" '{version:$v, api:1, sha256:$s, firma:$f}' > "$DIR/motor.json"
if ! gh release view motor >/dev/null 2>&1; then
  gh release create motor --prerelease --latest=false --title "Motor (se actualiza solo)" \
    --notes "Extractor de YouTube que la app descarga sola. No es una versión para instalar."
fi
# Primero el motor y después la descripción: así ningún teléfono ve una descripción nueva con el motor viejo.
gh release upload motor "$DIR/motor.jar" --clobber
gh release upload motor "$DIR/motor.json" --clobber
echo "::notice::Motor $VER publicado ($(( $(stat -c%s "$DIR/motor.jar") / 1024 )) KB)"
