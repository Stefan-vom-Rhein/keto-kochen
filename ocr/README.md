# Modelle der Texterkennung

`app/src/main/assets/ocr/` enthält zwei Modelle aus PP-OCRv6 small von [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR) (Apache-Lizenz 2.0):

- `zeilen.onnx` findet die Textzeilen auf einem Bild
- `zeichen.onnx` liest eine Zeile, `zeichen.txt` nennt die Zeichen in der Reihenfolge der Ausgabe

Gegenüber dem Original können sie nur lateinische Zeichen und speichern ihre Gewichte mit halber Genauigkeit. Zusammen sind sie
so 11 MB groß. Neu erzeugen, bis aufs Bit gleich:

```bash
pip install onnx==1.24.0 numpy==2.6.0
pip download --no-deps rapidocr==3.10.1 && unzip rapidocr-3.10.1-py3-none-any.whl 'rapidocr/models/*'
python ocr/kuerzen.py rapidocr/models app/src/main/assets/ocr
```
