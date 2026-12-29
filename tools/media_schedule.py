"""Install per-user launchd jobs for Lab index delivery and local candidate review."""
import os
from pathlib import Path
import plistlib
import subprocess
import sys

import lab


def install(name, script, option, schedule):
    label = 'dev.watchart.' + name
    path = Path.home() / 'Library/LaunchAgents' / (label + '.plist')
    path.parent.mkdir(parents=True, exist_ok=True)
    log = str(lab.ROOT / 'dist' / (name + '.log'))
    config = dict(Label=label, ProgramArguments=[sys.executable, str(lab.ROOT / 'tools' / script), option],
                  WorkingDirectory=str(lab.ROOT), StartCalendarInterval=schedule,
                  StandardOutPath=log, StandardErrorPath=log)
    if path.exists() and plistlib.loads(path.read_bytes()) != config:
        raise SystemExit(f'{label} already exists with different settings')
    path.write_bytes(plistlib.dumps(config))
    domain = f'gui/{os.getuid()}'
    if subprocess.run(['launchctl', 'print', domain + '/' + label], capture_output=True).returncode:
        subprocess.run(['launchctl', 'bootstrap', domain, path], check=True)
    print(label, 'loaded')


if __name__ == '__main__':
    (lab.ROOT / 'dist/009').mkdir(parents=True, exist_ok=True)
    install('media-index', 'media_index.py', '--weekly', dict(Hour=20, Minute=0))
    if '--queue' in sys.argv:
        install('media-queue', 'media_queue.py', '--live', dict(Weekday=1, Hour=20, Minute=30))
