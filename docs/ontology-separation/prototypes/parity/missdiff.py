import sys,glob,os
d=sys.argv[1]; ctx=int(sys.argv[2]) if len(sys.argv)>2 else 150
for cur in sorted(glob.glob(os.path.join(d,'*-current.txt'))):
    n=os.path.basename(cur)[:3]; rec=glob.glob(os.path.join(d,n+'-closest*'))
    a=open(cur).read(); b=open(rec[0]).read() if rec else ''
    p=0
    while p<min(len(a),len(b)) and a[p]==b[p]: p+=1
    s=0
    while s<min(len(a),len(b))-p and a[-1-s]==b[-1-s]: s+=1
    print(f'=== miss {n} vs {os.path.basename(rec[0]) if rec else None}: sizes cur {len(a)} rec {len(b)}; differing middle cur {len(a)-p-s} rec {len(b)-p-s} chars, starting at {p}')
    print('  before:', repr(a[max(0,p-ctx):p]))
    print('  REC   :', repr(b[p:len(b)-s][:ctx*3]))
    print('  CUR   :', repr(a[p:len(a)-s][:ctx*3]))
