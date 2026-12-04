# Pairs of recorded requests that share a long prefix but differ after masking: candidate noise fields.
import re,sys,collections
U=re.compile(r'(?i)\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b'); T=re.compile(r'\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?')
R=[(re.compile(r':timeout \d+'),':timeout <ms>'),(re.compile(r'(succeeded(?:, \d+ failed)?) \| \d+ ms'),r'\1 | <ms>'),(re.compile(r':orc/idempotency-key \\"sha256:[0-9a-f]+\\"'),'IDEM'),(re.compile(r'([a-z][a-z-]*-ms[\\"]*:?\s*)\d+'),r'\1<ms>')]
def mask(t):
    t=U.sub('<uuid>',t); t=T.sub('<time>',t)
    for r,s in R: t=r.sub(s,t)
    return t
texts=[]
for l in open(sys.argv[1]):
    i=l.find(':text "'); j=l.find(':response')
    texts.append(mask(l[i:j]))
seen=collections.Counter()
for a in range(len(texts)):
    for b in range(a+1,len(texts)):
        x,y=texts[a],texts[b]
        if x==y or abs(len(x)-len(y))>40: continue
        p=0; n=min(len(x),len(y))
        while p<n and x[p]==y[p]: p+=1
        s=0
        while s<n-p and x[-1-s]==y[-1-s]: s+=1
        if len(x)-p-s<60 and len(y)-p-s<60:
            k=(x[max(0,p-50):p], x[p:len(x)-s], y[p:len(y)-s])
            seen[(k[0][-40:])]+=1
            if seen[k[0][-40:]]<=1: print(a+1,b+1,repr(k[0]),'|',repr(k[1]),'vs',repr(k[2]))
