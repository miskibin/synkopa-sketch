"""Collects what the bench needs from GuitarSet's annotations: python scripts/guitarset_labels.py data"""
import collections, glob, json, os, sys
out={}
for f in sorted(glob.glob(sys.argv[1]+'/guitarset/ann/*.jams')):
    d=json.load(open(f));r={'notes':[],'chords':[],'played':[]}
    for a in d['annotations']:
        n=a['namespace'];x=a['data']
        if n=='note_midi': r['notes']+=[[round(o['time'],4),round(o['time']+o['duration'],4),round(o['value'],3)] for o in x]
        elif n=='tempo': r['bpm']=x[0]['value']
        elif n=='key_mode': r['key']=x[0]['value']
        elif n=='chord': r['played' if r['chords'] else 'chords']=[[o['time'],o['time']+o['duration'],o['value']] for o in x]
    r['notes'].sort(); out[os.path.basename(f)[:-5]]=r
json.dump(out,open(sys.argv[1]+'/guitarset/labels.json','w'))
