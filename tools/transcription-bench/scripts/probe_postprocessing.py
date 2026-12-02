"""Fase 5, sondeo: filtros (duración, aislamiento, rango), desplazamientos y ajuste de inicios a los picos de flujo espectral sobre la salida de MuScriptor small. Ninguno mejora el banco (ver CLAUDE.md). Uso: python scripts/probe_postprocessing.py"""
import sys, json, numpy as np
sys.path.insert(0,'.')
from pathlib import Path
from pintabench.config import Config
from pintabench.scoring import score_system
from pintabench.systems import read_notes_json
cfg=Config.load(None)
base={t:read_notes_json(Path(f'C:/pintagrama-tools/bench-work/{t}/baseline_engine-muscriptor-small.json')) for t in cfg.tracks}
def run(name,f):
    out={t:{k:(v if k=='drums' else f(v)) for k,v in o.items()} for t,o in base.items()}
    s=score_system(cfg,name,out)['summary']
    d=s['instrument_detection']
    print(f"{name:34s} F1 {s['multi_instrument_f1']*100:5.1f} bass {s['bass_onset_f1']*100:5.1f} other {s['other_onset_f1']*100:5.1f} leakR {s['other_leakage']*100:4.1f} detF1 {d['f']*100 if 'f' in d else d}")
def mindur(x):
    return lambda a: a[(a[:,1]-a[:,0])>=x] if len(a) else a
def isolated(w,minn=1):
    def f(a):
        if len(a)==0: return a
        t=a[:,0]; keep=[ (np.abs(t-t[i])<=w).sum()-1>=minn for i in range(len(a))]
        return a[np.array(keep)]
    return f
run('none',lambda a:a)
for x in (0.06,0.08,0.1,0.12,0.15): run(f'minDur {x}',mindur(x))
for w in (1.0,2.0,4.0): run(f'isolated w={w}',isolated(w))
def pitchrange(lo,hi): return lambda a: a[(a[:,2]>=lo)&(a[:,2]<=hi)]
for lo,hi in ((28,100),(24,108)): run(f'range {lo}-{hi}',pitchrange(lo,hi))
print('--- shifts')
def shift(dt): 
    def f(a):
        b=a.copy(); b[:,0]+=dt; b[:,1]+=dt; return b
    return f
for dt in (-0.04,-0.02,0.02,0.04): run(f'shift {dt}',shift(dt))
print('--- snapping')
import wave
def load(t):
    w=wave.open(f'C:/pintagrama-tools/bench-work/{t}/mix.wav'); sr=w.getframerate(); n=w.getnframes(); ch=w.getnchannels()
    x=np.frombuffer(w.readframes(n),dtype=np.int16).astype(np.float32)/32768
    if ch>1: x=x.reshape(-1,ch).mean(1)
    return x,sr
def onset_peaks(x,sr,hop=256,nfft=1024,thresh=1.0):
    win=np.hanning(nfft); frames=1+(len(x)-nfft)//hop
    idx=np.arange(nfft)[None,:]+hop*np.arange(frames)[:,None]
    S=np.abs(np.fft.rfft(x[idx]*win,axis=1)); S=np.log1p(100*S)
    flux=np.maximum(S[1:]-S[:-1],0).sum(1); flux=np.concatenate([[0],flux])
    # local normalisation
    k=int(0.5*sr/hop); mean=np.convolve(flux,np.ones(2*k+1)/(2*k+1),'same'); sd=np.sqrt(np.convolve((flux-mean)**2,np.ones(2*k+1)/(2*k+1),'same'))+1e-6
    z=(flux-mean)/sd
    peaks=[i for i in range(1,len(z)-1) if z[i]>thresh and z[i]>=z[i-1] and z[i]>z[i+1]]
    return np.array(peaks)*hop/sr
peaks={}
for t in cfg.tracks:
    x,sr=load(t); peaks[t]=onset_peaks(x,sr)
    print(t,len(peaks[t]),'onsets in',len(x)/sr,'s')
def run2(name,win):
    out={}
    for t,o in base.items():
        p=peaks[t]; res={}
        for k,a in o.items():
            if k=='drums' or len(a)==0: res[k]=a; continue
            b=a.copy()
            for i in range(len(b)):
                j=np.searchsorted(p,b[i,0]); c=[p[m] for m in (j-1,j) if 0<=m<len(p)]
                if c:
                    q=min(c,key=lambda v:abs(v-b[i,0]))
                    if abs(q-b[i,0])<=win: d=q-b[i,0]; b[i,0]+=d; b[i,1]+=d
            res[k]=b
        out[t]=res
    s=score_system(cfg,name,out)['summary']
    print(f"{name:34s} F1 {s['multi_instrument_f1']*100:5.1f} bass {s['bass_onset_f1']*100:5.1f} other {s['other_onset_f1']*100:5.1f} loose-bass {s['bass_onset_loose_f1']*100:5.1f}")
for w in (0.02,0.04,0.06,0.08): run2(f'snap {w}',w)
