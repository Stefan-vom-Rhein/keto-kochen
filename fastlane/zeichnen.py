# SPDX-License-Identifier: GPL-3.0-or-later
"""Zeichnet das App-Symbol und die Titelbilder von „Keto Kochen“: python3 fastlane/zeichnen.py

Alles ist aus Kreisen, Bögen und Geraden berechnet, ohne fremde Vorlage, gezeichnet am 30.12.2026 mit Claude Code.
Dieses Skript ist der Quelltext der Bilder. Sie stehen wie das ganze Projekt unter GPL-3.0-or-later.
Fremd ist nur die Schrift der Titelbilder, Liberation Sans unter der SIL Open Font License 1.1. Für Bilder, die mit ihr entstehen, gilt diese Lizenz nicht.
Braucht Pillow und die Schrift, unter Debian python3-pil und fonts-liberation.
"""
import math, pathlib
from PIL import Image, ImageDraw, ImageFont

ORDNER = pathlib.Path(__file__).resolve().parent
SYMBOL = ORDNER.parent / "app/src/main/res/drawable"

SCHALE, FLEISCH, INNEN = "#2E6B3A", "#A9CC52", "#F2F4BC"
KERN, KERNSCHATTEN, LICHT = "#7B4B2A", "#5F3820", "#B98552"
BLATT, BLATTSCHATTEN = "#6BAA45", "#4C8A38"
GRUND, SCHRIFT = "#FFE9B0", "#5A3D1E"           # GRUND steht auch als icon_background in strings.xml

# ---- Formen auf dem Raster 108 × 108 der Android-Symbole ----
# Eine Form ist eine Liste aus Bögen (Mitte x, y, Radius, Winkel von, bis; 0° ist rechts, 90° unten) und Punkten (x, y), der Reihe nach verbunden.


def birne(x, unten, gross, oben, klein, hohl, rand=0.0):
    """Zwei Kreise übereinander, an den Seiten mit hohlen Bögen glatt verbunden. [rand] macht die Form überall um dasselbe Stück schmaler."""
    hoch = unten - oben
    dy = ((gross + hohl) ** 2 - (klein + hohl) ** 2 + hoch * hoch) / (2 * hoch)
    dx = math.sqrt((gross + hohl) ** 2 - dy * dy)
    y = unten - dy
    a, b = math.degrees(math.atan2(y - oben, dx)), math.degrees(math.atan2(y - unten, dx))
    return [(x, oben, klein - rand, 180 - a, 360 + a), (x + dx, y, hohl + rand, 180 + a, 180 + b),
            (x, unten, gross - rand, b, 180 - b), (x - dx, y, hohl + rand, -b, -a)]


def kreis(x, y, r):
    return [(x, y, r, 0, 180), (x, y, r, 180, 360)]


def linse(x0, y0, x1, y1, r):
    """Zwei gleiche Bögen von Spitze zu Spitze"""
    lang = math.dist((x0, y0), (x1, y1))
    h = math.sqrt(r * r - lang * lang / 4) / lang
    form = []
    for ax, ay, bx, by in ((x0, y0, x1, y1), (x1, y1, x0, y0)):
        x, y = (ax + bx) / 2 - (by - ay) * h, (ay + by) / 2 + (bx - ax) * h
        a, b = math.degrees(math.atan2(ay - y, ax - x)), math.degrees(math.atan2(by - y, bx - x))
        form.append((x, y, r, a, b if b > a else b + 360))
    return form


def punkte(form, schritt=1.0):
    alle = []
    for t in form:
        if len(t) == 2:
            alle.append(t)
            continue
        x, y, r, a, b = t
        n = math.ceil(abs(b - a) / schritt)
        alle += [(x + r * math.cos(math.radians(a + (b - a) * i / n)), y + r * math.sin(math.radians(a + (b - a) * i / n))) for i in range(n + 1)]
    return alle


def lege(teile, grad=0.0, k=1.0, um=(54.0, 54.0)):
    """Dreht und vergrößert um den Punkt [um] und schiebt ihn in die Mitte."""
    c, s = math.cos(math.radians(grad)), math.sin(math.radians(grad))

    def punkt(x, y):
        return 54 + k * ((x - um[0]) * c - (y - um[1]) * s), 54 + k * ((x - um[0]) * s + (y - um[1]) * c)
    return [(farbe, [punkt(*t) if len(t) == 2 else (*punkt(t[0], t[1]), t[2] * k, t[3] + grad, t[4] + grad) for t in form]) for farbe, form in teile]


def einpassen(teile, radius):
    """Füllt den Kreis mit diesem Radius um die Mitte. Android zeigt vom Symbol sicher nur den Radius 33."""
    alle = [p for _, form in teile for p in punkte(form)]
    x, y, schritt = 54.0, 54.0, 0.01
    for _ in range(4000):       # tastet sich zur Mitte des kleinsten Kreises um alle Punkte
        weit = max(alle, key=lambda p: math.dist(p, (x, y)))
        x, y, schritt = x + (weit[0] - x) * schritt, y + (weit[1] - y) * schritt, schritt * .998
    return lege(teile, k=radius / max(math.dist(p, (x, y)) for p in alle), um=(x, y))


def avocado():
    """Halbe Avocado mit Stiel und Blatt, nach links geneigt. Was später kommt, liegt weiter oben."""
    def schicht(rand): return birne(54, 63.5, 20.5, 39.5, 10.8, 24, rand)
    blatt = linse(55.2, 29.2, 70, 21.5, 10.6)
    return einpassen(lege([
        (SCHALE, [(52.7, 30.5), (54.2, 24.4), (56.4, 25.0), (55.6, 30.5)]), (BLATT, blatt), (BLATTSCHATTEN, blatt[1:]),
        (SCHALE, schicht(0)), (FLEISCH, schicht(3)), (INNEN, schicht(6.4)),
        (KERNSCHATTEN, kreis(54, 64.1, 9.2)), (KERN, kreis(53.08, 63.18, 7.7)), (LICHT, kreis(50.7, 60.8, 1.84))], -22), 32.5)


# ---- Ausgabe ----

def weg(form):
    """Die Form als pathData"""
    def zahl(v): return f"{v:.2f}".rstrip("0").rstrip(".")
    def ort(t, winkel): return t if len(t) == 2 else (t[0] + t[2] * math.cos(math.radians(winkel)), t[1] + t[2] * math.sin(math.radians(winkel)))
    text, bei = "", None
    for t in form:
        start = ort(t, t[-2])
        if bei is None or math.dist(bei, start) > .02: text += f"{' L' if bei else 'M'}{zahl(start[0])},{zahl(start[1])}"
        bei = start
        if len(t) == 5:
            bei = ort(t, t[4])
            text += f" A{zahl(t[2])},{zahl(t[2])} 0 {int(abs(t[4] - t[3]) > 180)},{int(t[4] > t[3])} {zahl(bei[0])},{zahl(bei[1])}"
    return text + " Z"


def vektor(titel, wege):
    return (f"<!-- {titel}. Gezeichnet von fastlane/zeichnen.py, dort ändern. GPL-3.0-or-later -->\n"
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n'
            + "".join(f'    <path android:fillColor="{farbe}"{art} android:pathData="{d}" />\n' for farbe, art, d in wege) + "</vector>\n")


def einfarbig(teile):
    """Nur Umriss, Kern und Blatt. Android färbt sie auf Wunsch passend zum Hintergrundbild."""
    stiel, blatt, _, schale, fleisch, _, kern, _, _ = (weg(form) for _, form in teile)
    return vektor("Avocado für einfarbige Symbole", [("#FFFFFF", ' android:fillType="evenOdd"', f"{schale} {fleisch}")] + [("#FFFFFF", "", d) for d in (kern, stiel, blatt)])


def male(breite, hoehe, teile, k, x, y):
    """Ein Rasterschritt wird [k] Bildpunkte groß, die Mitte des Rasters liegt bei [x], [y]."""
    gross = Image.new("RGB", (breite * 4, hoehe * 4), GRUND)        # vierfach und dann verkleinert, das macht die Kanten weich
    stift = ImageDraw.Draw(gross)
    for farbe, form in teile:
        stift.polygon([(((px - 54) * k + x) * 4, ((py - 54) * k + y) * 4) for px, py in punkte(form, .5)], fill=farbe)
    return gross.resize((breite, hoehe), Image.LANCZOS)


def titelbild(teile, zeilen):
    bild = male(1024, 500, teile, 5.8, 222, 250)
    stift = ImageDraw.Draw(bild)
    def schreibe(x, y, text, art, groesse, farbe): stift.text((x, y), text, font=ImageFont.truetype(f"LiberationSans-{art}.ttf", groesse), fill=farbe, anchor="ls")
    schreibe(432, 238, "Keto Kochen", "Bold", 86, SCHALE)
    for i, zeile in enumerate(zeilen): schreibe(435, 298 + i * 44, zeile, "Regular", 33, SCHRIFT)
    return bild


if __name__ == "__main__":
    teile = avocado()
    (SYMBOL / "ic_foreground.xml").write_text(vektor("Halbe Avocado", [(farbe, "", weg(form)) for farbe, form in teile]), "utf-8")
    (SYMBOL / "ic_monochrome.xml").write_text(einfarbig(teile), "utf-8")
    for sprache, zeilen in {"de-DE": ("Rezepte, Wochenplan,", "Einkaufsliste und Kochmodus"), "en-US": ("Recipes, meal plan,", "shopping list and cooking mode")}.items():
        ziel = ORDNER / "metadata/android" / sprache / "images"
        ziel.mkdir(exist_ok=True)
        male(512, 512, teile, 512 / 72, 256, 256).save(ziel / "icon.png", optimize=True)      # Android zeigt 72 der 108 Rasterschritte
        titelbild(teile, zeilen).save(ziel / "featureGraphic.png", optimize=True)
