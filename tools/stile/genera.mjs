// Lo stile della mappa dell'app: i livelli del tema «light» di Protomaps (strade, edifici, parchi, metro, nomi in
// italiano dove ci sono). GitHub lo genera a ogni costruzione (android.yml); l'app mette al posto di __MAPPA__ il
// file .pmtiles scaricato sul telefono. Font e simboli sono nell'app (assets/mappa), così funziona senza rete.
import { layers, namedFlavor } from "@protomaps/basemaps";
import { writeFileSync } from "node:fs";

const out = process.argv[2];
const style = {
  version: 8,
  glyphs: "asset://mappa/fonts/{fontstack}/{range}.pbf",
  sprite: "asset://mappa/sprites/light",
  sources: {
    protomaps: {
      type: "vector",
      url: "pmtiles://__MAPPA__",
      attribution: "© OpenStreetMap · Protomaps",
    },
  },
  layers: layers("protomaps", namedFlavor("light"), { lang: "it" }),
};
// i nomi dei font senza spazi: sono anche i nomi delle cartelle in assets/mappa/fonts. Il devanagari (scritte
// indiane) non c'è nell'app: quelle poche scritte usano il font normale
const text = JSON.stringify(style)
  .replaceAll("Noto Sans Devanagari Regular v1", "Noto-Regular")
  .replaceAll("Noto Sans Regular", "Noto-Regular")
  .replaceAll("Noto Sans Medium", "Noto-Medium")
  .replaceAll("Noto Sans Italic", "Noto-Italic");
if (text.includes("Noto Sans")) throw new Error("un font che non c'è in assets/mappa/fonts");
writeFileSync(out, text);
console.log(`stile della mappa: ${style.layers.length} livelli`);
