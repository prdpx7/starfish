import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFile, readdir} from 'node:fs/promises';
import {basename, dirname, join} from 'node:path';

const read = path => readFile(new URL('../' + path, import.meta.url), 'utf8');
const config = await read('apps/ios/Configuration/Config.xcconfig');
const product = config.match(/^PRODUCT_NAME = (\w+)$/m)[1];
const prefix = 'dev.' + product.toLowerCase();

async function files(path, suffix) {
  const entries = await readdir(new URL('../' + path, import.meta.url), {withFileTypes: true});
  const nested = await Promise.all(entries.map(entry => entry.isDirectory()
    ? files(join(path, entry.name), suffix)
    : entry.name.endsWith(suffix) ? [join(path, entry.name)] : []));
  return nested.flat();
}

test('Android identities and launcher labels agree across shared, TV and phone configuration', async () => {
  for (const [module, id] of [['shared', 'core'], ['apps/tv', 'tv'], ['apps/android', 'mobile']]) {
    const gradle = await read(module + '/build.gradle.kts');
    assert.equal(gradle.match(/namespace = "([^"]+)"/)[1], `${prefix}.${id}`);
    if (module === 'shared') continue;
    assert.equal(gradle.match(/applicationId = "([^"]+)"/)[1], `${prefix}.${id}`);
    const manifest = await read(module + '/src/main/AndroidManifest.xml');
    assert.equal(manifest.match(/android:label="([^"]+)"/)[1], product);
  }
  assert.equal((await read('settings.gradle.kts')).match(/rootProject.name = "([^"]+)"/)[1], product);
});

test('Apple framework export, Swift import, linker and scheme use the same product identity', async () => {
  const core = (await read('shared/build.gradle.kts')).match(/baseName = "([^"]+)"/)[1];
  assert.equal(core, product + 'Core');
  assert.match(await read(`apps/ios/${product}/AppStore.swift`), new RegExp(`^import ${core}$`, 'm'));
  assert.equal((await read('apps/ios/build.py')).match(/^CORE = "([^"]+)"/m)[1], core);
  assert.equal(config.match(/^PRODUCT_BUNDLE_IDENTIFIER = (.+)$/m)[1], prefix + '.ios');
  const plist = await read('apps/ios/Info.plist');
  assert.match(plist, /<key>CFBundleDisplayName<\/key><string>\$\(PRODUCT_NAME\)<\/string>/);
  const project = await read(`apps/ios/${product}.xcodeproj/project.pbxproj`);
  assert.ok(project.includes(`"${core}"`));
  const scheme = await read(`apps/ios/${product}.xcodeproj/xcshareddata/xcschemes/${product}.xcscheme`);
  assert.ok(scheme.includes(`BuildableName="${product}.app"`));
  assert.ok(scheme.includes(`container:${product}.xcodeproj`));
});

test('every Kotlin package follows its renamed source path and shared namespace', async () => {
  for (const root of ['shared/src', 'apps/tv/src', 'apps/android/src', 'tests/android-fixtures']) {
    for (const path of await files(root, '.kt')) {
      const source = await read(path);
      const declared = source.match(/^package ([\w.]+)$/m)?.[1];
      assert.ok(declared?.startsWith(prefix + '.'), path);
      assert.ok(dirname(path).endsWith(declared.replaceAll('.', '/')), path);
      for (const imported of source.matchAll(/^import (dev\.[\w.*]+)/gm)) {
        assert.ok(imported[1].startsWith(prefix + '.'), `${basename(path)}: ${imported[1]}`);
      }
    }
  }
});
