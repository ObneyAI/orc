# Classify a run's unmatched requests: strength-missing / strength-extra / iteration-count / other.
import sys,glob,os
d=sys.argv[1]; kinds=[]
for cur in sorted(glob.glob(os.path.join(d,'*-current.txt'))):
    n=os.path.basename(cur)[:3]; rec=glob.glob(os.path.join(d,n+'-closest*'))
    a=open(cur).read(); b=open(rec[0]).read() if rec else ''
    p=0
    while p<min(len(a),len(b)) and a[p]==b[p]: p+=1
    ra,rb=a[p:p+200],b[p:p+200]
    if rb.startswith('Strengths') and not ra.startswith('Strengths'): kinds.append('strength-missing')
    elif ra.startswith('Strengths') and not rb.startswith('Strengths'): kinds.append('strength-extra')
    elif 'items) [current local binding' in a[p-40:p+40]: kinds.append('iteration-count')
    else: kinds.append('other')
print(' '.join(kinds) if kinds else 'none')
