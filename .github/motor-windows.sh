#!/usr/bin/env bash
# Arma el "motor" de las herramientas extra dentro de la carpeta del programa (Windows):
#   <programa>/motor/python.exe  + librerías + servidor.py, motor_pdf.py, lectura_voz.py
#   <programa>/motor/tesseract/tessdata/{spa,eng}.traineddata  (idiomas del OCR)
# Uso: bash .github/motor-windows.sh "carpeta del programa"
set -euo pipefail
DEST="$1"
MOTOR="$DEST/motor"
PYV=3.12.10
mkdir -p "$MOTOR"
curl -fsSL -o "$RUNNER_TEMP/py.zip" "https://www.python.org/ftp/python/$PYV/python-$PYV-embed-amd64.zip"
7z x "$RUNNER_TEMP/py.zip" -o"$MOTOR" > /dev/null
# el Python "de bolsillo" solo busca donde dice este archivo
printf 'python312.zip\r\n.\r\nLib\\site-packages\r\nLib\\site-packages\\win32\r\nLib\\site-packages\\win32\\lib\r\nLib\\site-packages\\Pythonwin\r\nimport site\r\n' > "$MOTOR/python312._pth"
python -m pip install --disable-pip-version-check --no-warn-script-location --target "$MOTOR/Lib/site-packages" \
  --only-binary=:all: pymupdf==1.28.2 pikepdf==10.17.0 pillow openpyxl python-docx pdfplumber==0.11.10 \
  lameenc==1.8.5 pywin32 pyttsx3==2.98 comtypes
cp pdfsam-tools/pdfsam-foliado/src/main/motor/*.py "$MOTOR/"
mkdir -p "$MOTOR/tesseract/tessdata"
for l in spa eng; do
  curl -fsSL -o "$MOTOR/tesseract/tessdata/$l.traineddata" \
    "https://github.com/tesseract-ocr/tessdata_best/raw/main/$l.traineddata"
done
# quitar lo que no hace falta (pesa y no se usa)
find "$MOTOR" -name "__pycache__" -type d -prune -exec rm -rf {} + || true
rm -rf "$MOTOR/Lib/site-packages/bin" || true
# prueba: que el motor arranque y responda, y que cada librería cargue
printf '{"id":1,"fn":"ayudas.hola","args":{}}\n' | "$MOTOR/python.exe" -X utf8 -u "$MOTOR/servidor.py" | tee "$RUNNER_TEMP/hola.txt"
grep -q '"ok"' "$RUNNER_TEMP/hola.txt"
grep -q '"ocr": true' "$RUNNER_TEMP/hola.txt" || { echo "EL OCR NO QUEDO LISTO"; exit 1; }
"$MOTOR/python.exe" -X utf8 -c "import fitz, pikepdf, PIL, openpyxl, docx, pdfplumber, lameenc, win32com.client, pyttsx3; print('librerias OK', fitz.__doc__)"
# las voces de Windows (deja preparado lo que comtypes arma la primera vez)
"$MOTOR/python.exe" -X utf8 -c "import pyttsx3; e=pyttsx3.init(); print('voces:', [v.name for v in e.getProperty('voices')])" || true
du -sh "$MOTOR"
