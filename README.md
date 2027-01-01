# Viaggi

App Android per i viaggi: **guida della città e mappa che funzionano senza internet**, il programma giorno per
giorno, «Torna a casa» con la freccia, frasi e numeri utili. Un'app sola per tutti i viaggi: ogni città è una
**guida** da scaricare col Wi-Fi prima di partire.

## Cosa fa

- **Mappa senza rete**: la zona della città (dati OpenStreetMap, ritagliati da Protomaps) disegnata da MapLibre,
  con i luoghi a pallini colorati per categoria, la casa e la propria posizione. I posti per la colazione hanno la tazzina, quelli
  per pranzo e cena le posate: «☕ Colazione» e «🍴 Pranzo e cena» lasciano solo quelli, con la spesa (€, €€, €€€) e i minuti a piedi da casa. Tocco su un luogo: la scheda;
  tocco lungo: «Aggiungi un luogo qui».
- **Luoghi**: l'elenco con la foto piccola di ogni luogo; le schede della guida con una foto per farsi un'idea (da Wikimedia Commons, scaricata con la guida:
  si vede senza rete, un tocco la apre intera), orari, giorni di chiusura (l'app segna quelli che cadono nei giorni del
  viaggio), prezzo, prenotazione, metro, durata, consiglio; da 1 a 3 stelle per l'importanza (le mettete voi e passano agli altri col viaggio) e «visto»; in ordine di distanza da te.
- **Programma**: un riquadro per giorno, con luoghi e note (volo, pranzo, check-in) e l'ora. «Aggiungi» apre i luoghi
  con la foto, da cercare per nome (segna quelli chiusi quel giorno o già in programma), oppure la nota con le parole
  più comuni a un tocco; l'ora si sceglie dall'orologio, o «Senza ora».
- **Torna a casa**: freccia verso l'alloggio con bussola e GPS, distanza e minuti a piedi, indirizzo grande da
  mostrare al tassista con la frase nella lingua del posto.
- **Utili**: voli e note del viaggio, numeri di emergenza (si chiamano col tocco), frasi divise per situazione (al
  caffè, in metro, in farmacia…) che il telefono legge ad alta voce, consigli pratici, meteo dei giorni del viaggio (Open-Meteo, tenuto per quando non c'è rete).
- **Il viaggio da un telefono all'altro col QR** (o per messaggio), senza account e senza internet.
  Un codice con `"integra": true` non sostituisce il viaggio: unisce le sue tappe a quelle che ci sono già.
- **Scambio automatico** (facoltativo): con una piccola «cassetta» sul proprio NAS ([server/](server/)) i telefoni
  si passano da soli le modifiche quando c'è rete. Il viaggio ci arriva cifrato con una chiave che sta solo nel QR;
  le modifiche diverse fatte da due telefoni si uniscono.
- **Il menu dell'omino**, come negli Effemeridi: passare e ricevere il viaggio, cambiarlo, guide e mappe, la versione
  con l'aggiornamento (pallino rosso quando ce n'è uno, scaricato con la barra di avanzamento), il link per
  installare l'app su un altro telefono, le **idee e richieste** (si scrivono un po' alla volta e si mandano tutte
  insieme su WhatsApp).

## Cosa sta dove

- **Su GitHub, pubblico**: il codice, le guide (`guide/<città>/guida.json`, con le foto in `guide/<città>/foto/`) e le mappe (release `mappa-<città>`).
  Niente di personale.
- **Solo sui telefoni**: il viaggio, cioè date, alloggio, voli, programma, luoghi aggiunti. Dice dove si dorme e
  quando casa è vuota: passa solo col QR o per messaggio, mai su GitHub. Con lo scambio automatico anche dalla vostra cassetta, cifrato:
  lì c'è solo testo illeggibile.

## Una guida nuova

1. `guide/<città>/guida.json`: centro, `bbox` (ovest, sud, est, nord), lingua, frase per il tassista, emergenze,
   frasi (ognuna col suo `gruppo`, la situazione), consigli e luoghi (vedi `guide/parigi/guida.json`). `versione` cresce a ogni modifica: l'app se
   ne accorge quando si apre con la rete e aggiorna la guida da sola (la mappa resta a mano).
2. Le foto: per ogni luogo `"foto": {"file": "<nome del file su Wikimedia Commons>"}` (facoltativa una
   `"didascalia"`), poi `python tools/foto/foto.py <città>` (serve Pillow: `python -m pip install pillow`). Scarica
   le foto larghe 800 pixel in `guide/<città>/foto/` e scrive nella guida autore e licenza, che l'app mostra sotto
   la foto. Per cambiare una foto basta cambiare `file` e rilanciarlo.
3. `guide/<città>/mappa.json`: nome, `bbox` e `maxzoom` della mappa (15 basta per camminare).
4. La città in `guide/indice.json`.
5. Al push GitHub ritaglia la mappa (`.github/workflows/mappe.yml`) e la pubblica nella release `mappa-<città>`.
   Per rifarla (strade aggiornate): Actions › Mappe › Run workflow.

## Costruzione

GitHub Actions (`.github/workflows/android.yml`) genera lo stile della mappa (`tools/stile`, tema «light» di
Protomaps), prova e costruisce l'app e su `main` la pubblica come release `viaggi-N` («Viaggi 1.N», `viaggi.apk`).
L'app si aggiorna da lì. Segreti del repository: `ANDROID_KEYSTORE` (la chiave `viaggi.p12` in base64) e
`ANDROID_KEYSTORE_PASSWORD`.

## Crediti

Mappe © [OpenStreetMap](https://www.openstreetmap.org/copyright) (ODbL), ritaglio da
[Protomaps](https://protomaps.com); disegno con [MapLibre](https://maplibre.org); foto dei luoghi da
[Wikimedia Commons](https://commons.wikimedia.org), ognuna con autore e licenza nella scheda; font Noto Sans (OFL); meteo
[Open-Meteo](https://open-meteo.com); QR con [ZXing](https://github.com/zxing/zxing).
