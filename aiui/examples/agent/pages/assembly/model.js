import { project } from './pose.js';
import { mapRay } from './alignment.js';

export const modes=['assembled','exploded','battery','section'];
const heights={assembled:[0,.018,.035,.058],exploded:[0,.105,.215,.33],battery:[0,.018,.22,.068],section:[0,.028,.054,.082]};
export function layout(mode) {
  return [...heights[mode],mode==='battery'?.25:0,mode==='section'?.54:1];
}
export function interpolate(from,to,t) {
  const s=Math.min(1,Math.max(0,t));
  return from.map((v,i)=>v+(to[i]-v)*s*s*(3-2*s));
}

export function drawModel(ctx,pose,l,w,h,offset=[0,0],fit=null) {
  const focal=Math.hypot(w,h)/(2*Math.tan(Math.PI/12));
  const point=(x,y,z)=>{
    const [u,v,depth]=project(pose,x,y,z);
    if(fit) {
      const [a,b]=mapRay(fit,u,v);
      return [a*w,b*h,depth];
    }
    return [w/2+offset[0]+u*focal,h/2+offset[1]+v*focal,depth];
  };
  const faces=[];
  const side=[[0,1,5,4],[1,2,6,5],[2,3,7,6],[3,0,4,7],[4,5,6,7],[0,1,2,3]];
  // Clipping all layers and details with the same plane exposes a real section.
  function box(x1,y1,x2,y2,z,thick,brightness,shift=0) {
    x2=Math.min(x2,-.15+.30*l[5]);
    if(x2<=x1) return;
    const corners=[[x1,y1],[x2,y1],[x2,y2],[x1,y2]];
    const p=[...corners.map(([x,y])=>point(x+shift,y,z)),...corners.map(([x,y])=>point(x+shift,y,z+thick))];
    for (const ids of side) {
      const coords=ids.map(i=>p[i]);
      if(coords.some(q=>q[2]<=.02)) continue;
      faces.push({coords,depth:coords.reduce((n,q)=>n+q[2],0)/4,brightness});
    }
  }
  box(-.15,-.26,.15,.26,l[0],.016,145);
  box(-.13,-.235,.13,.235,l[1],.010,200);
  box(-.105,-.195,-.035,-.12,l[1]+.010,.006,240);
  box(.018,-.18,.098,-.135,l[1]+.010,.004,194);
  box(-.105,-.096,.105,.173,l[2],.017,253);
  box(-.064,-.113,-.017,-.092,l[2]+.003,.007,231);
  box(-.14,-.249,.14,.249,l[3],.011,225,l[4]);
  box(-.116,-.206,.116,.198,l[3]+.011,.001,155,l[4]);
  box(-.035,-.227,.035,-.219,l[3]+.011,.001,243,l[4]);
  faces.sort((a,b)=>b.depth-a.depth);
  ctx.lineWidth=2;
  for(const {coords,brightness} of faces) {
    ctx.beginPath();
    ctx.moveTo(coords[0][0],coords[0][1]);
    for(let i=1;i<coords.length;i++) ctx.lineTo(coords[i][0],coords[i][1]);
    ctx.closePath();
    ctx.fillStyle='#000000'; ctx.fill();
    ctx.strokeStyle='rgb(0,'+brightness+',0)'; ctx.stroke();
  }
}
