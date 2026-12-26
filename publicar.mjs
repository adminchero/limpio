// Publica en GitHub la última versión compilada, para que los celulares se actualicen.
// Uso: node publicar.mjs "Qué cambió" [carpeta del APK]
// Entra con la sesión que Git guarda en Windows; la clave no se muestra ni se guarda.
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';

const [notas, carpeta = 'app/build/outputs/apk/release'] = process.argv.slice(2);
if (!notas) throw new Error('Falta decir qué cambió');
const git = (args, input) => execFileSync('git', args, { cwd: import.meta.dirname, input, encoding: 'utf8' }).trim();
if (git(['status', '--porcelain'])) throw new Error('Hay cambios sin guardar en Git');
git(['fetch', 'origin']);
if (git(['rev-parse', 'HEAD']) !== git(['rev-parse', 'origin/main'])) throw new Error('Falta subir los cambios a GitHub');

const { versionName: version, outputFile } = JSON.parse(readFileSync(`${carpeta}/output-metadata.json`, 'utf8')).elements[0];
const token = /^password=(.+)$/m.exec(git(['credential', 'fill'], 'protocol=https\nhost=github.com\n\n'))[1];
const pedir = async (url, method, body, tipo = 'application/json') => {
  const r = await fetch(url, { method, body, headers: { Authorization: `Bearer ${token}`, 'Content-Type': tipo } });
  if (!r.ok) throw new Error(`GitHub respondió ${r.status}: ${(await r.text()).slice(0, 300)}`);
  return r.json();
};

const API = 'https://api.github.com/repos/adminchero/limpio/releases';
// En borrador hasta que estén los dos archivos: el celular nunca ve una versión a medias.
const r = await pedir(API, 'POST', JSON.stringify({
  tag_name: `v${version}`, target_commitish: git(['rev-parse', 'HEAD']), name: `Limpio ${version}`, body: notas, draft: true,
}));
const subir = (nombre, datos, tipo) => pedir(`${r.upload_url.replace(/\{.*/, '')}?name=${nombre}`, 'POST', datos, tipo);
await subir('limpio.apk', readFileSync(`${carpeta}/${outputFile}`), 'application/vnd.android.package-archive');
await subir('version.json', JSON.stringify({ version, notas }));
const { html_url } = await pedir(`${API}/${r.id}`, 'PATCH', JSON.stringify({ draft: false, make_latest: 'true' }));
console.log(`Publicada la ${version}: ${html_url}`);
