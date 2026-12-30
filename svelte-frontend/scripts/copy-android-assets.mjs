import { cp, mkdir, readdir, rm, stat } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));
const frontendDir = path.resolve(scriptDir, '..');
const sourceDir = path.join(frontendDir, 'public');
const targetDir = path.resolve(frontendDir, '..', 'android-app', 'app', 'src', 'main', 'assets');

async function findFiles(dir) {
    const entries = await readdir(dir, { withFileTypes: true });
    const files = [];
    for (const entry of entries) {
        const fullPath = path.join(dir, entry.name);
        if (entry.isDirectory()) files.push(...await findFiles(fullPath));
        else files.push(fullPath);
    }
    return files;
}

const required = ['index.html', 'global.css', 'build/bundle.js', 'build/bundle.css'];
for (const relativePath of required) {
    const fullPath = path.join(sourceDir, relativePath);
    try {
        await stat(fullPath);
    } catch {
        throw new Error(`Missing build output: ${relativePath}. Run the Android build command from svelte-frontend.`);
    }
}

const files = await findFiles(sourceDir);
if (!files.some(file => file.toLowerCase().endsWith('.wasm'))) {
    throw new Error('The Rust WebAssembly file was not found in the frontend build output.');
}

await rm(targetDir, { recursive: true, force: true });
await mkdir(targetDir, { recursive: true });
await cp(sourceDir, targetDir, { recursive: true });
console.log(`Copied ${files.length} offline web assets into android-app/app/src/main/assets.`);
