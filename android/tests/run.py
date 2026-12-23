import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
from urllib.request import urlopen


TESTS = Path(__file__).resolve().parent
ANDROID = TESTS.parent
BUILD = ANDROID / 'build'
JSON_URL = 'https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar'
JSON_SHA256 = '3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed'


def json_for_jvm():
    jar = BUILD / JSON_URL.rsplit('/', 1)[1]
    if jar.is_file():
        data = jar.read_bytes()
    else:
        with urlopen(JSON_URL, timeout=30) as response:
            data = response.read()
    if hashlib.sha256(data).hexdigest() != JSON_SHA256:
        raise ValueError(f'Invalid SHA-256 for {jar.name}')
    if not jar.is_file():
        jar.write_bytes(data)
    return jar


def main():
    jdk = Path(os.environ['JAVA_HOME']) / 'bin'
    BUILD.mkdir(exist_ok=True)
    jar = json_for_jvm()
    core = [p for p in (ANDROID / 'src').rglob('*.java') if not p.name.endswith('Activity.java')]
    with tempfile.TemporaryDirectory(dir=BUILD) as classes:
        subprocess.run([jdk / 'javac', '-encoding', 'UTF-8', '-cp', jar, '-d', classes,
                        *core, *sorted(TESTS.rglob('*.java'))], check=True)
        for case in sorted(TESTS.glob('*Test.java')):
            subprocess.run([jdk / 'java', '-ea', '-Dfile.encoding=UTF-8', '-cp', classes + os.pathsep + str(jar),
                            'com.liteask.android.' + case.stem], check=True)


if __name__ == '__main__':
    main()
