import os
import re
import subprocess
import unittest
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
NS = '{http://schemas.android.com/apk/res/android}'


class AndroidContract(unittest.TestCase):
    def setUp(self):
        manifest = ROOT / 'AndroidManifest.xml'
        self.assertTrue(manifest.is_file(), 'The Android entry point is missing')
        self.manifest = ET.parse(manifest).getroot()
        self.app = self.manifest.find('application')

    def test_reader_actions(self):
        exported = [a for a in self.app.findall('activity') if a.get(NS + 'exported') == 'true']
        self.assertEqual([a.get(NS + 'name') for a in exported], ['.MainActivity'])
        filters = exported[0].findall('intent-filter')
        for action in ['PROCESS_TEXT', 'SEND', 'MAIN']:
            with self.subTest(action=action):
                matches = [f for f in filters if any(a.get(NS + 'name') == 'android.intent.action.' + action
                                                      for a in f.findall('action'))]
                self.assertEqual(len(matches), 1)
                category = 'LAUNCHER' if action == 'MAIN' else 'DEFAULT'
                self.assertIn('android.intent.category.' + category,
                              [c.get(NS + 'name') for c in matches[0].findall('category')])
                self.assertEqual([d.get(NS + 'mimeType') for d in matches[0].findall('data')],
                                 [] if action == 'MAIN' else ['text/plain'])

    def test_minimal_surface(self):
        self.assertEqual([p.get(NS + 'name') for p in self.manifest.findall('uses-permission')],
                         ['android.permission.INTERNET'])
        for item in ['service', 'provider', 'receiver', 'activity-alias']:
            self.assertFalse(self.app.findall(item))
        for attr in ['allowBackup', 'usesCleartextTraffic']:
            self.assertEqual(self.app.get(NS + attr), 'false')
        self.assertNotEqual(self.app.get(NS + 'debuggable'), 'true')
        self.assertEqual(self.manifest.find('uses-sdk').get(NS + 'minSdkVersion'), '23')

    def test_signed_artifact(self):
        version = self.manifest.get(NS + 'versionName')
        default = ROOT / 'build' / f'LiteAsk-android-{version}.apk'
        apk = Path(os.environ.get('LITEASK_APK', default))
        self.assertTrue(apk.is_file(), 'Build the APK before running the artifact tests')
        self.assertLess(apk.stat().st_size, 256 * 1024)
        with zipfile.ZipFile(apk) as package:
            names = package.namelist()
            self.assertEqual([n for n in names if n.endswith('.dex')], ['classes.dex'])
            self.assertFalse(any(n.startswith(('lib/', 'assets/')) for n in names))
            dex = package.read('classes.dex')
            for activity in self.app.findall('activity'):
                name = self.manifest.get('package') + activity.get(NS + 'name')
                descriptor = 'L' + name.replace('.', '/') + ';'
                self.assertTrue(descriptor.encode() in dex, f'{name} missing from DEX')
            self.assertTrue(b'android.intent.extra.PROCESS_TEXT' in dex, 'No selected-text handler in DEX')
            self.assertFalse(b'Landroid/webkit/WebView;' in dex, 'Avoid loading a WebView in the reader')
        sdk = Path(os.environ.get('ANDROID_HOME') or os.environ['ANDROID_SDK_ROOT'])
        tools = sdk / 'build-tools' / '34.0.0'
        java = Path(os.environ['JAVA_HOME']) / 'bin' / 'java'
        subprocess.run([tools / 'zipalign', '-c', '4', apk], check=True)
        subprocess.run([java, '-jar', tools / 'lib/apksigner.jar', 'verify', apk], check=True)
        dump = subprocess.check_output([tools / 'aapt', 'dump', 'xmltree', apk, 'AndroidManifest.xml'])
        xml = dump.decode('utf-8')
        entry = [part for part in re.split(r'\bE: intent-filter\b', xml)
                 if 'android.intent.action.PROCESS_TEXT' in part]
        self.assertEqual(len(entry), 1)
        self.assertIn('android.intent.category.DEFAULT', entry[0])
        self.assertIn('text/plain', entry[0])
        self.assertNotIn('android:debuggable', xml)


if __name__ == '__main__':
    unittest.main()
