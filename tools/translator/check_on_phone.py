#!/usr/bin/env python3
"""Translates the signs of signs.tsv into Russian on a connected phone and shows the time and the closeness to the hand-made answers.

Needs: adb; pip install sacrebleu; the Snapdragon build of llama.cpp, unpacked, from
https://github.com/ggml-org/llama.cpp/releases (checked with b13729, llama-b13729-bin-android-arm64-snapdragon.tar.gz);
the model Hy-MT3-1.8B-Q4_K_M.gguf from https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF

    ANDROID_SERIAL=... check_on_phone.py <llama folder with bin and lib> <model.gguf> [HTP0 | GPUOpenCL | none]

none is the processor alone. Everything is put into one folder of its own on the phone and removed at the end.
"""
import json, os, pathlib, subprocess, sys, time, urllib.request
import sacrebleu

if len(sys.argv) < 3 or 'ANDROID_SERIAL' not in os.environ: sys.exit(__doc__)
engine, model = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
device = sys.argv[3] if len(sys.argv) > 3 else 'HTP0'
HOME, PORT = '/data/local/tmp/raya-translator', 18190
NAMES = {'cs': 'Czech', 'de': 'German', 'nl': 'Dutch', 'en': 'English'}
signs = [l.split('\t') for l in (pathlib.Path(__file__).parent / 'signs.tsv').read_text('utf8').splitlines() if l and l[0] != '#']


def adb(*words): return subprocess.run(['adb', *words], check=True, capture_output=True, text=True).stdout.strip()


def ask(language, text):
    # The name of the language matters: without it «Nouzový východ» came out as «Западное утро».
    prompt = (f'Translate the following {NAMES[language]} text into Russian. Note that you should **only output the translated '
              f'result without any additional explanation**:\n\n{text}')
    body = json.dumps({'messages': [{'role': 'user', 'content': prompt}], 'temperature': 0, 'max_tokens': 300}).encode()
    request = urllib.request.Request(f'http://127.0.0.1:{PORT}/v1/chat/completions', body, {'Content-Type': 'application/json'})
    return json.load(urllib.request.urlopen(request, timeout=60))['choices'][0]['message']['content'].strip()


try:
    adb('shell', f'mkdir -p {HOME}')
    adb('push', str(engine / 'bin' / 'llama-server'), *map(str, sorted((engine / 'lib').glob('*.so'))), HOME)
    adb('push', str(model), f'{HOME}/model.gguf')
    adb('forward', f'tcp:{PORT}', f'tcp:{PORT}')
    began = time.time()
    adb('shell', f'cd {HOME}; chmod 755 llama-server; LD_LIBRARY_PATH=.:/system/lib64:/vendor/lib64 ADSP_LIBRARY_PATH={HOME} '
        f'nohup ./llama-server -m model.gguf --host 127.0.0.1 --port {PORT} -c 2048 -np 1 -t 4 -dev {device} '
        f'-ngl {0 if device == "none" else 99} >log.txt 2>&1 </dev/null & echo $! >{HOME}/pid')
    for _ in range(120):
        try: urllib.request.urlopen(f'http://127.0.0.1:{PORT}/health', timeout=2); break
        except OSError: time.sleep(.25)
    else: sys.exit('The model did not start:\n' + adb('shell', f'tail -5 {HOME}/log.txt'))
    print(f'loaded in {time.time() - began:.1f} s')
    answers, times = [], []
    for language, text, _ in signs:
        at = time.time(); answers.append(ask(language, text)); times.append(1000 * (time.time() - at))
    for (language, text, right), answer in zip(signs, answers): print(f'{language} {text}\n   {answer}\n   ({right})')
    times.sort()
    score = sacrebleu.corpus_chrf(answers, [[right for *_, right in signs]], word_order=2).score
    print(f'{device}: {len(signs)} signs, chrF++ {score:.1f}, median {times[len(times) // 2]:.0f} ms, longest {times[-1]:.0f} ms')
finally:
    subprocess.run(['adb', 'shell', f'[ -f {HOME}/pid ] && kill $(cat {HOME}/pid); sleep 1; rm -rf {HOME}'])
    subprocess.run(['adb', 'forward', '--remove', f'tcp:{PORT}'], capture_output=True)
