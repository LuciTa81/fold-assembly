// Board coordinates use its fitted square width as one unit. Y points down.
const centres = [[-.34,-.34],[.34,-.34],[.34,.34],[-.34,.34]];
const offsets = [[-.102,-.102],[.102,-.102],[.102,.102],[-.102,.102]];
const dot = (a,b) => a.reduce((sum,v,i) => sum+v*b[i],0);
const scale = (a,k) => a.map(v=>v*k);
const unit = a => scale(a,1/Math.hypot(...a));
const cross = (a,b) => [a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]];

function leastSquares(rows) {
  const n=rows[0].length-1;
  const m = Array.from({length:n},(_,i)=>Array.from({length:n+1},(_,j)=>rows.reduce((sum,r)=>sum+r[i]*r[j],0)));
  for (let i=0;i<n;i++) {
    let best=i;
    for(let j=i+1;j<n;j++) if(Math.abs(m[j][i])>Math.abs(m[best][i])) best=j;
    if(Math.abs(m[best][i])<1e-10) return null;
    [m[i],m[best]]=[m[best],m[i]];
    m[i]=scale(m[i],1/m[i][i]);
    for(let j=0;j<n;j++) if(j!==i) {
      const k=m[j][i];
      for(let c=i;c<=n;c++) m[j][c]-=k*m[i][c];
    }
  }
  return m.map(row=>row[n]);
}

// Fit the rigid pose to the observed corners. This matters most with two adjacent tags.
function refine(pose,pairs) {
  for(let iteration=0;iteration<6;iteration++) {
    const rows=[];
    for(const [x,y,targetU,targetV] of pairs) {
      const [a,b,c]=pose.xAxis.map((v,i)=>x*v+y*pose.yAxis[i]);
      const z=c+pose.t[2],u=(a+pose.t[0])/z,v=(b+pose.t[1])/z;
      rows.push([-u*b,c+u*a,-b,1,0,-u,(targetU-u)*z],[-c-v*b,v*a,a,0,1,-v,(targetV-v)*z]);
    }
    const step=leastSquares(rows);
    if(!step || Math.hypot(...step)>.4 || Math.hypot(...step)<1e-7) break;
    const rotate=axis=>unit(axis.map((v,i)=>v+cross(step,axis)[i]));
    pose.xAxis=rotate(pose.xAxis);
    const ny=rotate(pose.yAxis);
    pose.yAxis=unit(ny.map((v,i)=>v-dot(ny,pose.xAxis)*pose.xAxis[i]));
    pose.zAxis=cross(pose.xAxis,pose.yAxis);
    pose.t=pose.t.map((v,i)=>v+step[i+3]);
  }
}

export function estimatePose(markers,w,h) {
  const banks=[new Map(),new Map(),new Map(),new Map()];
  for (const m of markers) if(m.id>=4 && m.id<20) banks[(m.id>>2)-1].set(m.id,m);
  const bank=banks.indexOf(banks.reduce((a,b)=>a.size>=b.size?a:b));
  const group=banks[bank];
  if(group.size<2) return null;
  const focal=.8*Math.max(w,h);
  const rows=[], pairs=[];
  for(const [id,m] of group) {
    const centre=centres[id%4];
    offsets.forEach(([dx,dy],i)=>{
      const x=centre[0]+dx,y=centre[1]+dy;
      const u=(m.corners[i].x-w/2)/focal,v=(m.corners[i].y-h/2)/focal;
      pairs.push([x,y,u,v]);
      rows.push([x,y,1,0,0,0,-x*u,-y*u,u],[0,0,0,x,y,1,-x*v,-y*v,v]);
    });
  }
  const a=leastSquares(rows);
  if(!a) return null;
  const colX=[a[0],a[3],a[6]],colY=[a[1],a[4],a[7]];
  const size=2/(Math.hypot(...colX)+Math.hypot(...colY));
  const xAxis=unit(colX),yAxis=unit(colY.map((v,i)=>v-dot(colY,xAxis)*xAxis[i]));
  const pose={xAxis,yAxis,zAxis:cross(xAxis,yAxis),t:scale([a[2],a[5],1],size),bank};
  refine(pose,pairs);
  const err=pairs.reduce((sum,[x,y,u,v])=>{
    const p=project(pose,x,y,0);
    return sum+(p[0]-u)**2+(p[1]-v)**2;
  },0);
  const rms=Math.sqrt(err/pairs.length)*focal;
  return Number.isFinite(rms) && rms<Math.max(3,.012*w) && pose.zAxis[2]>.10 ? pose : null;
}

export function project(pose,x,y,height) {
  const p=pose.t.map((v,i)=>v+x*pose.xAxis[i]+y*pose.yAxis[i]-height*pose.zAxis[i]);
  return [p[0]/p[2],p[1]/p[2],p[2]];
}
