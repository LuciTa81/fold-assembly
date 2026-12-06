// Fractions of the visible display. The wearer moves the board centre onto each target.
export const targets=[[.38,.38],[.62,.38],[.62,.62],[.38,.62]];

// A single correspondence corrects translation at the chosen demonstration distance.
export function centreFit(previous,u,v,w,h) {
  const f=Math.hypot(w,h)/(2*Math.tan(Math.PI/12));
  const fit=previous?[...previous]:[f/w,0,.5,0,f/h,.5];
  const [x,y]=mapRay(fit,u,v);
  fit[2]+=.5-x; fit[5]+=.5-y;
  return fit;
}

export function fitAlignment(samples) {
  if(samples.length!==targets.length) return null;
  const average=a=>a.reduce((s,v)=>s+v,0)/a.length;
  const u=average(samples.map(p=>p[0])),v=average(samples.map(p=>p[1]));
  let xx=0,xy=0,yy=0;
  const rhs=[[0,0],[0,0]];
  samples.forEach(([a,b],i)=>{
    const x=a-u,y=b-v;
    xx+=x*x; xy+=x*y; yy+=y*y;
    for(let j=0;j<2;j++) {
      rhs[j][0]+=x*(targets[i][j]-.5); rhs[j][1]+=y*(targets[i][j]-.5);
    }
  });
  const det=xx*yy-xy*xy;
  if(det<1e-9 || det<.005*(xx+yy)**2) return null;
  const fit=rhs.flatMap(([a,b])=>{
    const x=(yy*a-xy*b)/det,y=(xx*b-xy*a)/det;
    return [x,y,.5-x*u-y*v];
  });
  if(!fit.every(Number.isFinite)) return null;
  for(let i=0;i<samples.length;i++) {
    const [x,y]=mapRay(fit,...samples[i]);
    if(Math.hypot(x-targets[i][0],y-targets[i][1])>.035) return null;
  }
  return fit;
}

export function mapRay(fit,u,v) {
  return [fit[0]*u+fit[1]*v+fit[2],fit[3]*u+fit[4]*v+fit[5]];
}
