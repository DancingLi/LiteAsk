import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile


ROOT = Path(__file__).resolve().parent
OUT = ROOT / 'build'
NS = '{http://schemas.android.com/apk/res/android}'


def run(*args, **kwargs):
    subprocess.run(args, check=True, **kwargs)


def main():
    parser = argparse.ArgumentParser(description='Build and verify LiteAsk with Android SDK 34 and JDK 17')
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--test', action='store_true', help='Local test build with a separate app ID and test key')
    mode.add_argument('--keystore', type=Path, help='Release PKCS12 file. Set LITEASK_STORE_PASS or use the prompt.')
    parser.add_argument('--alias', default='liteask')
    args = parser.parse_args()
    sdk = os.getenv('ANDROID_HOME') or os.getenv('ANDROID_SDK_ROOT')
    if not sdk or not os.getenv('JAVA_HOME'):
        parser.error('Set ANDROID_HOME and JAVA_HOME')
    jdk = Path(os.environ['JAVA_HOME']) / 'bin'
    tools = Path(sdk) / 'build-tools/34.0.0'
    platform = Path(sdk) / 'platforms/android-34/android.jar'
    java = jdk / 'java'
    manifest = ROOT / 'AndroidManifest.xml'
    metadata = ET.parse(manifest).getroot()
    version = metadata.attrib[NS + 'versionName']
    minimum = metadata.find('uses-sdk').attrib[NS + 'minSdkVersion']
    package = metadata.attrib['package']
    OUT.mkdir(exist_ok=True)
    if args.test:
        package += '.test'
        version += '-test'
        args.keystore = OUT / 'test.p12'
        os.environ['LITEASK_STORE_PASS'] = 'android'
        if not args.keystore.exists():
            run(jdk / 'keytool', '-genkeypair', '-keystore', args.keystore, '-storetype', 'PKCS12',
                '-storepass:env', 'LITEASK_STORE_PASS', '-alias', args.alias, '-keyalg', 'RSA',
                '-keysize', '2048', '-validity', '3650', '-dname', 'CN=LiteAsk Test')
    if not args.keystore.is_file():
        parser.error('Missing signing keystore')
    with tempfile.TemporaryDirectory(dir=OUT) as work:
        tmp = Path(work)
        classes = tmp / 'classes'
        classes.mkdir()
        resources = tmp / 'resources.zip'
        unsigned = tmp / 'unsigned.apk'
        aligned = tmp / 'aligned.apk'
        signed = tmp / f'LiteAsk-android-{version}.apk'
        run(tools / 'aapt2', 'compile', '--dir', ROOT / 'res', '-o', resources)
        run(tools / 'aapt2', 'link', '-I', platform, '--manifest', manifest, '--java', tmp,
            '--rename-manifest-package', package, '-o', unsigned, resources)
        sources = sorted((ROOT / 'src').rglob('*.java'))
        boot = os.pathsep.join(map(str, [platform, tools / 'core-lambda-stubs.jar']))
        run(jdk / 'javac', '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-g:none',
            '-bootclasspath', boot, '-d', classes, *sources, *tmp.rglob('R.java'))
        run(java, '-cp', tools / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release',
            '--lib', platform, '--min-api', minimum, '--output', tmp, *sorted(classes.rglob('*.class')))
        with zipfile.ZipFile(unsigned, 'a', compression=zipfile.ZIP_DEFLATED) as apk:
            apk.write(tmp / 'classes.dex', 'classes.dex')
        run(tools / 'zipalign', '4', unsigned, aligned)
        password = ['--ks-pass', 'env:LITEASK_STORE_PASS'] if 'LITEASK_STORE_PASS' in os.environ else []
        run(java, '-jar', tools / 'lib/apksigner.jar', 'sign', '--ks', args.keystore,
            '--ks-key-alias', args.alias, *password, '--v4-signing-enabled', 'false', '--out', signed, aligned)
        run(sys.executable, ROOT / 'tests/test_android.py', env={**os.environ, 'LITEASK_APK': str(signed)})
        artifact = OUT / signed.name
        shutil.copyfile(signed, artifact)
        print(f'{artifact} ({artifact.stat().st_size:,} bytes)')
        print('SHA-256', hashlib.sha256(artifact.read_bytes()).hexdigest())


if __name__ == '__main__':
    main()
