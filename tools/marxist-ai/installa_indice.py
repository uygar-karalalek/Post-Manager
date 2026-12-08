"""Installs the marxist.com search index made on Colab into Post Manager.

    python3 installa_indice.py CARTELLA_CON_I_FILE

The folder must contain chunks.parquet, embeddings.npy and info.json (from Drive .../index/).
Writes passaggi.jsonl + embeddings.npy + info.json in ~/.local/share/post-manager/marxist-ai/
(or $XDG_DATA_HOME/post-manager/marxist-ai/). Needs: pip install pyarrow numpy
"""
import json, os, shutil, sys
from pathlib import Path

import numpy as np
import pyarrow.parquet as pq

src = Path(sys.argv[1]).expanduser()
dest = Path(os.environ.get('XDG_DATA_HOME') or Path.home() / '.local/share') / 'post-manager' / 'marxist-ai'
dest.mkdir(parents=True, exist_ok=True)

emb = np.load(src / 'embeddings.npy', mmap_mode='r')
table = pq.read_table(src / 'chunks.parquet')
if emb.dtype != np.float16 or emb.ndim != 2:
    sys.exit(f'embeddings.npy should be a float16 matrix, it is {emb.dtype} {emb.shape}')
if table.num_rows != emb.shape[0]:
    sys.exit(f'chunks.parquet has {table.num_rows} rows but embeddings.npy has {emb.shape[0]}')

keep = [c for c in ('title', 'url', 'date', 'author', 'category', 'book', 'topics', 'text') if c in table.column_names]
tmp = dest / 'passaggi.jsonl.part'
with open(tmp, 'w', encoding='utf-8') as out:
    for batch in table.select(keep).to_batches(10_000):
        for row in batch.to_pylist():
            out.write(json.dumps({k: ('' if v is None else str(v)) for k, v in row.items()}, ensure_ascii=False) + '\n')
tmp.replace(dest / 'passaggi.jsonl')

for name in ('embeddings.npy', 'info.json'):
    shutil.copyfile(src / name, dest / (name + '.part'))
    (dest / (name + '.part')).replace(dest / name)
print(f'{table.num_rows:,} passages x {emb.shape[1]} -> {dest}')
