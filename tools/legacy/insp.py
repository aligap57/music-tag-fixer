import mutagen, mutagen.id3, struct, sys
def dims(b):
    if b[:2]==b'\xff\xd8':
        i=2
        while i<len(b):
            if b[i]!=0xff: i+=1; continue
            m=b[i+1]; l=struct.unpack('>H',b[i+2:i+4])[0]
            if 0xc0<=m<=0xcf and m not in (0xc4,0xc8,0xcc): h,w=struct.unpack('>HH',b[i+5:i+9]); return (w,h)
            i+=2+l
    return None
for f in sys.argv[1:]:
    if f.endswith('mp3'):
        t=mutagen.id3.ID3(f); raw=open(f,'rb').read()
        print(f, 'v2.%d'%t.version[1], 'v1' if raw[-128:-125]==b'TAG' else 'no-v1', 'pad', t._padding if hasattr(t,'_padding') else '?', sorted(t.keys()))
        for k,v in t.items():
            if k.startswith('APIC'): print('  APIC', v.type, repr(v.desc), v.mime, len(v.data), dims(v.data))
            if k.startswith('USLT'): print('  USLT', v.encoding, v.lang, repr(v.desc), len(v.text))
            if k.startswith('SYLT'): print('  SYLT', v.encoding, v.lang, v.format, v.type, repr(v.desc), len(v.text))
            if k.startswith('COMM'): print('  COMM', v.encoding, v.lang, repr(v.desc), repr(v.text[0][:60]))
    else:
        m=mutagen.File(f); print(f, {k:(str(v)[:40]) for k,v in (m.tags.items() if m.tags else [])} if not f.endswith('m4a') else sorted(m.tags.keys()))
        if f.endswith('m4a') and 'covr' in m.tags: c=m.tags['covr'][0]; print('  covr', c.imageformat, len(c), dims(bytes(c)))
        if f.endswith('flac'):
            for p in m.pictures: print('  pic', p.type, repr(p.desc), p.mime, p.width, p.height, p.depth, p.colors, len(p.data))
            print('  vendor', m.tags.vendor if m.tags else None)
