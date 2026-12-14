"""
Le foto dei luoghi di una guida, da Wikimedia Commons (licenze libere).

In guide/<città>/guida.json ogni luogo può avere
    "foto": {"file": "<nome del file su Commons, senza «File:»>", "didascalia": "<facoltativa>"}
Lo script scarica le foto che mancano in guide/<città>/foto/<luogo>.jpg (larghe 800 pixel, leggere) e scrive nella
guida l'autore e la licenza, che l'app mostra sotto la foto. Poi va alzata la «versione» della guida (e di
guide/indice.json), così i telefoni propongono di aggiornarla.

    python tools/foto/foto.py parigi            le foto che mancano (o il cui file su Commons è cambiato)
    python tools/foto/foto.py parigi --tutte    le riscarica tutte

Serve Pillow (python -m pip install pillow) per rimpicciolire le foto.
"""
import html
import io
import json
import re
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

from PIL import Image

LARGHEZZA = 800
QUALITA = 78
# Commons chiede ai programmi di presentarsi; le richieste vanno piano, altrimenti risponde 429
UA = {"User-Agent": "ViaggiGuideFoto/1.0 (python urllib)"}
API = "https://commons.wikimedia.org/w/api.php?"


def scarica(url: str) -> bytes:
    for prova in range(8):
        try:
            time.sleep(1)
            return urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60).read()
        except Exception as e:  # 429 e reti lente: si aspetta e si riprova
            attesa = 15 * (prova + 1)
            print(f"  riprovo fra {attesa} s ({e})", file=sys.stderr)
            time.sleep(attesa)
    raise SystemExit("Commons non risponde: riprova più tardi.")


def testo(valore: str) -> str:
    """L'autore come lo scrive Commons (HTML, link) in testo semplice."""
    valore = re.sub(r"<[^>]+>", "", valore)
    return re.sub(r"\s+", " ", html.unescape(valore)).strip()


def informazioni(file_commons: list[str]) -> dict[str, dict]:
    """Per ogni file: l'indirizzo della copia larga 960 pixel, l'autore e la licenza."""
    risultato = {}
    for i in range(0, len(file_commons), 40):
        gruppo = file_commons[i:i + 40]
        q = urllib.parse.urlencode({
            "action": "query", "format": "json", "prop": "imageinfo", "iiprop": "url|extmetadata",
            "iiurlwidth": 960, "titles": "|".join("File:" + f for f in gruppo),
        })
        r = json.loads(scarica(API + q))
        # Commons scrive i nomi con gli spazi: si ritrovano quelli chiesti
        nomi = {n["to"]: n["from"] for n in r["query"].get("normalized", [])}
        for pagina in r["query"]["pages"].values():
            nome = nomi.get(pagina["title"], pagina["title"])[len("File:"):]
            if "imageinfo" not in pagina:
                continue
            ii = pagina["imageinfo"][0]
            meta = ii.get("extmetadata", {})
            risultato[nome] = {
                "url": ii.get("thumburl") or ii["url"],
                "autore": testo(meta.get("Artist", {}).get("value", "")) or "autore sconosciuto",
                "licenza": testo(meta.get("LicenseShortName", {}).get("value", "")),
            }
    return risultato


def main() -> None:
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    citta = sys.argv[1]
    tutte = "--tutte" in sys.argv[2:]
    radice = Path(__file__).resolve().parents[2] / "guide" / citta
    percorso = radice / "guida.json"
    guida = json.loads(percorso.read_text(encoding="utf-8"))
    cartella = radice / "foto"
    cartella.mkdir(exist_ok=True)

    luoghi = guida["luoghi"]
    senza = [l["id"] for l in luoghi if not l.get("foto", {}).get("file")]
    da_fare = [l for l in luoghi if l.get("foto", {}).get("file") and (
        tutte or not (cartella / f"{l['id']}.jpg").exists()
        or l["foto"].get("scaricato") != l["foto"]["file"] or not l["foto"].get("licenza"))]
    info = informazioni(sorted({l["foto"]["file"] for l in da_fare})) if da_fare else {}

    for luogo in da_fare:
        foto = luogo["foto"]
        dati = info.get(foto["file"]) or info.get(foto["file"].replace("_", " "))
        if dati is None:
            print(f"{luogo['id']}: «{foto['file']}» non c'è su Commons")
            continue
        immagine = Image.open(io.BytesIO(scarica(dati["url"]))).convert("RGB")
        if immagine.width > LARGHEZZA:
            immagine = immagine.resize((LARGHEZZA, round(immagine.height * LARGHEZZA / immagine.width)), Image.LANCZOS)
        destinazione = cartella / f"{luogo['id']}.jpg"
        immagine.save(destinazione, "JPEG", quality=QUALITA, optimize=True, progressive=True)
        foto["autore"] = dati["autore"]
        foto["licenza"] = dati["licenza"]
        # quale file di Commons c'è nella cartella: se si cambia «file», al giro dopo si riscarica
        foto["scaricato"] = foto["file"]
        print(f"{luogo['id']}: {destinazione.stat().st_size // 1024} KB · {dati['autore']} · {dati['licenza']}")

    # le foto di luoghi tolti dalla guida
    ids = {l["id"] for l in luoghi if l.get("foto", {}).get("file")}
    for vecchia in cartella.glob("*.jpg"):
        if vecchia.stem not in ids:
            vecchia.unlink()
            print(f"tolta {vecchia.name}")

    percorso.write_text(json.dumps(guida, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    peso = sum(f.stat().st_size for f in cartella.glob("*.jpg"))
    print(f"\n{len(ids)} foto, {peso / 1_048_576:.1f} MB in tutto")
    if senza:
        print("senza foto: " + ", ".join(senza))


if __name__ == "__main__":
    main()
