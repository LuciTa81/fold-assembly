import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { AR } from '../examples/agent/pages/assembly/aruco.js';
import { estimatePose,project } from '../examples/agent/pages/assembly/pose.js';
import { layout,drawModel,modes } from '../examples/agent/pages/assembly/model.js';
import { assemblyTools } from '../examples/agent/pages/assembly/tools.js';
import { targets,fitAlignment,mapRay,centreFit } from '../examples/agent/pages/assembly/alignment.js';
const root=process.argv[2];
const detector=new AR.Detector({dictionaryName:'FOLD'});
for(const item of JSON.parse(readFileSync(path.join(root,'fixtures.json')))) {
  const {width:w,height:h}=item;
  const found=detector.detect({width:w,height:h,data:readFileSync(path.join(root,item.file))});
  const pose=estimatePose(found,w,h);
  assert.equal(new Set(found.map(m=>m.id)).size,item.count,item.name);
  if(item.count<2) { assert.equal(pose,null); continue; }
  assert.ok(pose,item.name);
  assert.equal(modes[pose.bank],item.name);
  const samples=[[0,0,0],[.08,-.10,.16]];
  const errors=samples.map((p,i)=>{
    const [u,v]=project(pose,...p);
    return Math.hypot(u*w*.8+w/2-item.expected[i][0],v*w*.8+h/2-item.expected[i][1]);
  });
  assert.ok(Math.max(...errors)<3,item.name+' reprojection: '+errors.join(','));
  let strokes=0;
  const ctx={stroke(){strokes++},fill(){},beginPath(){},closePath(){},moveTo(x,y){assert.ok(Number.isFinite(x+y))},lineTo(x,y){assert.ok(Number.isFinite(x+y))}};
  drawModel(ctx,pose,layout(item.name),480,640);
  assert.ok(strokes>=20);
  console.log(item.name,item.count+' markers; pixel errors '+errors.map(v=>v.toFixed(2)).join(', '));
}
let mode=modes[0];
const [set,read]=assemblyTools(v=>{mode=v;},()=>({mode,tracking:true}));
const opt={signal:new AbortController().signal};
for(const mode of modes) {
  assert.equal(set.execute({mode},opt).mode,mode);
  assert.equal(read.execute({},opt).mode,mode);
}
assert.throws(()=>set.execute({mode:'bad'},opt));
console.log('All four local commands passed; one-marker target hidden.');
const readings=targets.map(([x,y])=>[.27*x+.06*y-.16,-.04*x+.32*y-.12]);
const fit=fitAlignment(readings);
assert.ok(fit);
for(const [x,y] of [...targets,[.5,.5],[.4,.56]]) {
  const p=mapRay(fit,.27*x+.06*y-.16,-.04*x+.32*y-.12);
  assert.ok(Math.hypot(p[0]-x,p[1]-y)<1e-6);
}
assert.equal(fitAlignment(Array(4).fill([.1,.1])),null);
for(const old of [null,fit]) {
  const shifted=centreFit(old,.12,-.06,480,640);
  const p=mapRay(shifted,.12,-.06);
  assert.ok(Math.hypot(p[0]-.5,p[1]-.5)<1e-8);
  if(old) for(const i of [0,1,3,4]) assert.equal(shifted[i],old[i]);
}
console.log('Four-point display calibration passed centre, corners and degenerate samples.');

// Exercise the same key handler as the glasses, with an in-memory album.
const pageText=readFileSync(new URL('../examples/agent/pages/assembly/index.ink',import.meta.url),'utf8');
const pageScript=pageText.match(/<script setup>([\s\S]*?)<\/script>/)[1]
  .replace(/^\s*import[^;]+;\r?\n/gm,'').replace('export default','return');
const saved=[];
class CanvasStub {
  constructor(width,height){ this.width=width; this.height=height; }
  getContext(){ return {fillRect(){},drawImage(){},fillText(){},flush(){}}; }
  async convertToBlob(){ return new Blob(['still'],{type:'image/png'}); }
}
const page=new Function('Canvas','navigator','configuration','interpolate',pageScript)(
  CanvasStub,{mediaLibrary:{requestAuthorization:async()=>'granted',save:async(blob)=>saved.push(blob.type)}},
  {backendURL:''},()=>[]);
page.data={width:480,height:640,hint:''};
page.setData=p=>Object.assign(page.data,p);
page.generation=1; page.ink=new CanvasStub().getContext(); page.frameStarted=Date.now();
await page.toggleVoice();
assert.match(page.notice,/사진 한 장/);
assert.deepEqual(saved,[]);
await page.toggleVoice(); page.paint(); page.paint();
await new Promise(resolve=>setTimeout(resolve,0));
assert.deepEqual(saved,['image/png']);
console.log('Two confirmed taps save exactly one PNG in the mock album.');
