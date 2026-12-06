"""Create synthetic tilted, rotated and partly hidden Fold targets for the AIX tests."""
import json
import sys
from pathlib import Path
import cv2
import numpy as np
from phone_board import make_board, centres, scenes

out = Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=True)
w,h=384,320
k=np.array([[.8*w,0,w/2],[0,.8*w,h/2],[0,0,1]],dtype=float)
square=np.array([[-.5,-.5,0],[.5,-.5,0],[.5,.5,0],[-.5,.5,0]])
src=np.float32([[0,0],[999,0],[999,999],[0,999]])
items=[]
for i,(name,rot,count) in enumerate([('assembled',[0,0,0],4),('exploded',[.42,-.15,.20],4),('battery',[-.28,.38,1.6],2),('section',[.12,-.38,-1.3],3),('assembled',[0,0,0],1)]):
    board=make_board(name)
    for x,y in centres[count:]:
        board[y-132:y+132,x-132:x+132]=40
    r=np.array(rot,dtype=float)
    t=np.array([.06,-.02,1.65])
    dest=cv2.projectPoints(square,r,t,k,None)[0].reshape(-1,2).astype('float32')
    image=cv2.warpPerspective(board,cv2.getPerspectiveTransform(src,dest),(w,h),borderValue=40)
    cv2.cvtColor(image,cv2.COLOR_GRAY2RGBA).tofile(out/f'{i}.rgba')
    test_points=[[0,0,0],[.08,-.1,-.16]]
    expected=cv2.projectPoints(np.array(test_points,dtype=float),r,t,k,None)[0].reshape(-1,2).tolist()
    items.append(dict(name=name,count=count,width=w,height=h,file=f'{i}.rgba',expected=expected))
(out/'fixtures.json').write_text(json.dumps(items),encoding='utf-8')
