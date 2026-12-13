# La cassetta di Viaggi

Un piccolo server per lo **scambio automatico**: ogni telefono lascia qui l'ultima versione del viaggio e prende
quella degli altri, quando c'è rete. Senza, l'app funziona lo stesso e il viaggio passa col QR.

- **Non sa leggere niente.** Il telefono cifra il viaggio (AES-GCM) con una chiave ricavata dal codice del viaggio,
  che sta solo nel QR; il nome del file sulla cassetta viene dallo stesso codice. Chi non ha il QR non lo trova e
  non lo apre.
- **Niente password, niente account, niente registro delle richieste.** Al più 300 richieste in 10 minuti per
  indirizzo, 256 KB per viaggio, 1000 viaggi.
- **Solo Python**, nessuna libreria: `viaggi_server.py`. Prove: `python -m unittest test_server`.

## Sul NAS (QNAP con Container Station)

Via SSH, una volta sola:

```sh
cd /share/Container
docker run --rm -v /share/Container:/work -w /work alpine/git clone https://github.com/gianlucafalzone/viaggi.git viaggi
cd viaggi/server && mkdir -p data && docker compose up -d --build
curl http://127.0.0.1:8087/salute        # deve rispondere: ok
```

Da fuori casa con **Tailscale Funnel** (HTTPS pubblico; i telefoni non hanno bisogno di Tailscale). Funnel accetta
solo le porte 443, 8443 e 10000:

```sh
TS="$(getcfg Tailscale Install_Path -f /etc/config/qpkg.conf)/tailscale"
$TS funnel --bg --https=10000 8087
$TS funnel status
```

L'indirizzo da mettere nell'app (omino › Scambio automatico) è `https://<nome-del-nas>.ts.net:10000`.

**Aggiornare** la cassetta (di rado):

```sh
cd /share/Container/viaggi
docker run --rm -v "$PWD":/work -w /work alpine/git pull
cd server && docker compose up -d --build
```

**Spegnerla**: `$TS funnel --https=10000 off` e `docker compose down` (in `server`). I viaggi cifrati stanno in
`server/data`: i telefoni ne hanno comunque una copia intera.
