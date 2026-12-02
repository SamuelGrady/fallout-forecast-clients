#!/usr/bin/env python3
"""Generate the mod's resources from this repository's asset pack and Open Protocol docs.

usage: sync_assets.py <fallout-forecast-clients repo root> <output resources dir>

Run by Gradle before every build (task `syncGameAssets`); the output lives under build/ and is not committed.

- GLB models, map sidecars and physics  -> assets/falloutforecast/ff/...   (read by the mod's loader)
- protocol data (game-data, level-markers) -> assets/falloutforecast/ff/protocol/
- item icons / map previews             -> assets/falloutforecast/textures/...  (drawn by Minecraft's GUI)
- VT323 / Barlow fonts                  -> assets/falloutforecast/font/ (+ ttf providers)
- every sound cue and music layer       -> assets/falloutforecast/sounds/ff/*.ogg + sounds.json (needs ffmpeg)
"""
import json, os, shutil, subprocess, sys

clients, res = sys.argv[1], sys.argv[2]
src = os.path.join(clients, 'assets')
ns = os.path.join(res, 'assets', 'falloutforecast')
ff = os.path.join(ns, 'ff')

def copy(rel_src, rel_dst=None):
    a = os.path.join(src, rel_src)
    b = os.path.join(ff, rel_dst or rel_src)
    os.makedirs(os.path.dirname(b), exist_ok=True)
    shutil.copyfile(a, b)

for sub in ['maps', 'characters', 'weapons', 'props', 'projectiles']:
    for root, _, files in os.walk(os.path.join(src, sub)):
        for f in files:
            if f.endswith(('.glb', '.json')):
                copy(os.path.relpath(os.path.join(root, f), src))
copy('manifest.json')
copy('audio/sound_map.json')

proto = os.path.join(clients, 'docs', 'open-protocol')
os.makedirs(os.path.join(ff, 'protocol'), exist_ok=True)
for f in ['game-data.json', 'level-markers.json', 'open-protocol-schema.json']:
    shutil.copyfile(os.path.join(proto, f), os.path.join(ff, 'protocol', f))

# textures for the GUI
tex = os.path.join(ns, 'textures')
os.makedirs(os.path.join(tex, 'items'), exist_ok=True)
for f in os.listdir(os.path.join(src, 'ui', 'items')):
    if f.endswith('.png'):
        shutil.copyfile(os.path.join(src, 'ui', 'items', f), os.path.join(tex, 'items', f))
# the pack has no Service Revolver icon; the Lucky Penny is the same revolver model
for missing, donor in [('service_revolver', 'lucky_penny_revolver')]:
    dst = os.path.join(tex, 'items', missing + '.png')
    if not os.path.exists(os.path.join(src, 'ui', 'items', missing + '.png')):
        shutil.copyfile(os.path.join(tex, 'items', donor + '.png'), dst)
os.makedirs(os.path.join(tex, 'ui'), exist_ok=True)
for f in ['title_street.png', 'harbor.png', 'maple_hollow.png']:
    shutil.copyfile(os.path.join(src, 'ui', f), os.path.join(tex, 'ui', f))
shutil.copyfile(os.path.join(tex, 'ui', 'title_street.png'), os.path.join(tex, 'ui', 'pinecrest.png'))

# fonts: Minecraft's ttf provider
font = os.path.join(ns, 'font')
os.makedirs(font, exist_ok=True)
shutil.copyfile(os.path.join(src, 'fonts', 'VT323-Regular.ttf'), os.path.join(font, 'vt323.ttf'))
shutil.copyfile(os.path.join(src, 'fonts', 'BarlowCondensed-SemiBold.ttf'), os.path.join(font, 'barlow.ttf'))
for name, ttf, size in [('vt323', 'vt323.ttf', 11.0), ('vt323_big', 'vt323.ttf', 22.0), ('barlow', 'barlow.ttf', 10.0)]:
    with open(os.path.join(font, name + '.json'), 'w') as fh:
        json.dump({'providers': [{'type': 'ttf', 'file': 'falloutforecast:' + ttf, 'shift': [0, 1],
                                  'size': size, 'oversample': 3.0}]}, fh)

# audio -> mono ogg (Minecraft only positions mono sounds)
smap = json.load(open(os.path.join(src, 'audio', 'sound_map.json')))
snd_dir = os.path.join(ns, 'sounds', 'ff')
os.makedirs(snd_dir, exist_ok=True)
sounds = {}
entries = [(k, v, False) for k, v in smap.get('cues', {}).items()]
entries += [(k, v, False) for k, v in smap.get('ambience_loops', {}).items()]
entries += [(k, v, True) for k, v in smap.get('music', {}).items()]
done = set()
for cue, info, stream in entries:
    if cue in done:
        continue
    done.add(cue)
    a = os.path.join(src, info['file'])
    b = os.path.join(snd_dir, cue + '.ogg')
    if not os.path.exists(b) or os.path.getmtime(b) < os.path.getmtime(a):
        subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-i', a, '-ac', '1', '-c:a', 'libvorbis',
                        '-q:a', '4', b], check=True)
    sounds[cue] = {'sounds': [{'name': 'falloutforecast:ff/' + cue, 'stream': stream,
                               'attenuation_distance': 48}]}
with open(os.path.join(ns, 'sounds.json'), 'w') as fh:
    json.dump(sounds, fh, indent=1)

# mod icon: centre crop of the title art
icon = os.path.join(ns, 'icon.png')
subprocess.run(['ffmpeg', '-loglevel', 'error', '-y', '-i', os.path.join(src, 'ui', 'title_street.png'),
                '-vf', 'crop=ih:ih,scale=128:128:flags=neighbor', icon], check=True)

# language file
os.makedirs(os.path.join(ns, 'lang'), exist_ok=True)
with open(os.path.join(ns, 'lang', 'en_us.json'), 'w') as fh:
    lang = {'menu.falloutforecast.play': 'Fallout Forecast',
            'key.categories.falloutforecast': 'Fallout Forecast'}
    names = {'forward': 'Move Forward', 'back': 'Move Back', 'left': 'Strafe Left', 'right': 'Strafe Right',
             'jump': 'Jump', 'sprint': 'Sprint', 'crouch': 'Crouch', 'crouch_alt': 'Crouch (alt)', 'fire': 'Fire / Claw',
             'aim': 'Aim Down Sights', 'reload': 'Reload', 'interact': 'Interact / Revive / Decon', 'drop': 'Drop Item',
             'frag': 'Frag Grenade', 'dome': 'Shield Dome', 'tarp': 'Toggle Tarp', 'ping': 'Ping',
             'ping_alt': 'Ping (alt)', 'ready': 'Ready Up', 'loadout': 'Loadout', 'slot1': 'Slot 1', 'slot2': 'Slot 2',
             'slot3': 'Slot 3', 'slot4': 'Slot 4', 'slot5': 'Slot 5', 'retro': 'Toggle VHS / PS1 Look', 'chat': 'Chat'}
    for k, v in names.items():
        lang['key.falloutforecast.' + k] = v
    json.dump(lang, fh, indent=1)
print('synced', len(sounds), 'sounds')
