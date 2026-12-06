<script setup>
  import wx from 'wx';
  import { AR } from './aruco.js';
  import { estimatePose, project } from './pose.js';
  import { modes, layout, interpolate, drawModel } from './model.js';
  import { assemblyTools } from './tools.js';
  import { targets, fitAlignment, centreFit } from './alignment.js';
  import { createAgoraVoiceSession, createHttpVoiceBackend } from '../../lib/agora-aiui/voice.js';
  import configuration from '../../configuration.js';

  export default {
    data:{width:480,height:640,hint:'폰 마커를 바라보세요'},
    onLoad() {
      const info=wx.getWindowInfo?.() || {};
      this.setData({width:info.windowWidth || 480,height:info.windowHeight || 640});
      this.generation=0;
      this.detector=new AR.Detector({dictionaryName:'FOLD'});
      this.mode='assembled';
      this.layers=layout(this.mode);
      this.from=this.layers;
      this.to=this.layers;
      this.changedAt=0;
      this.lastBank=-1;
      this.offset=[0,0];
      try {
        const saved=wx.getStorageSync('foldAlignment');
        if(Array.isArray(saved) && saved.length===2 && saved.every(Number.isFinite)) this.offset=saved;
        const fit=wx.getStorageSync('foldAlignment4');
        if(Array.isArray(fit) && fit.length===6 && fit.every(Number.isFinite)) this.fit=fit;
      } catch {}
    },
    onReady() {
      this.ink=wx.createCanvasContext('assembly');
      this.ready=true;
      if(!this.hidden) this.resume();
    },
    onShow() { this.hidden=false; if(this.ready) this.resume(); },
    onHide() { this.hidden=true; this.release(); },
    onUnload() { this.hidden=true; this.release(); },
    resume() {
      if(this.active) return;
      this.active=true;
      const generation=++this.generation;
      this.lastBank=-1;
      this.cameraProblem='';
      this.frameErrors=0;
      this.frameCount=0; this.tagCount=0; this.cameraStage='카메라 여는 중';
      this.frameStarted=Date.now(); this.range=0; this.mirrored=false;
      this.timer=setInterval(()=>this.paint(),60);
      this.startCamera(generation);
    },
    async startCamera(generation) {
      try {
        const stream=await navigator.mediaDevices.getUserMedia({audio:false,video:{width:{ideal:1280},height:{ideal:720}}});
        if(this.generation!==generation) { stream.getTracks().forEach(t=>t.stop()); return; }
        this.stream=stream;
        this.camera=new ImageCapture(stream.getVideoTracks()[0]);
        this.cameraStage='첫 프레임 대기';
        this.sample(generation);
      } catch(error) {
        if(this.generation===generation) this.cameraProblem='카메라 열기 오류 '+(error?.name || '');
      }
    },
    async sample(generation) {
      let bitmap;
      try {
        bitmap=await this.camera.grabFrame();
        if(this.generation!==generation) return;
        const k=Math.min(1,576/Math.max(bitmap.width,bitmap.height));
        const w=Math.max(1,Math.round(bitmap.width*k)),h=Math.max(1,Math.round(bitmap.height*k));
        if(!this.buffer || this.bufW!==w || this.bufH!==h) {
          this.buffer=new Canvas(w,h);
          this.pixels=this.buffer.getContext('2d');
          this.bufW=w; this.bufH=h;
        }
        this.pixels.drawImage(bitmap,0,0,w,h);
        const frame=this.pixels.getImageData(0,0,w,h);
        let data=frame.data,lo=255,hi=0;
        for(let p=0;p<data.length;p+=252) { lo=Math.min(lo,data[p]); hi=Math.max(hi,data[p]); }
        this.range=hi-lo;
        this.frameCount++; this.frameStarted=Date.now();
        const flip=this.mirrored || (!this.tracking() && this.frameCount%4===0);
        if(flip) {
          if(!this.flipped || this.flipped.length!==data.length) this.flipped=new Uint8ClampedArray(data.length);
          for(let y=0;y<h;y++) for(let x=0;x<w;x++) {
            const dest=(y*w+x)*4,src=(y*w+w-1-x)*4;
            this.flipped[dest]=data[src]; this.flipped[dest+1]=data[src+1]; this.flipped[dest+2]=data[src+2];
          }
          data=this.flipped;
        }
        const markers=this.range>10?this.detector.detect({width:w,height:h,data}):[];
        const pose=estimatePose(markers,w,h);
        this.tagCount=new Set(markers.filter(m=>m.id>=4 && m.id<20).map(m=>m.id)).size;
        if(pose) {
          this.mirrored=flip;
          this.pose=pose; this.seenAt=Date.now();
          if(this.lastBank!==pose.bank) {
            this.lastBank=pose.bank; this.change(modes[pose.bank]);
          }
        }
        this.frameErrors=0; this.cameraProblem='';
      } catch(error) {
        if(this.generation===generation && ++this.frameErrors>=2) this.cameraProblem='프레임 오류 '+String(error?.message || error).slice(0,48);
      } finally {
        bitmap?.close?.();
        if(this.generation===generation) this.next=setTimeout(()=>this.sample(generation),60);
      }
    },
    change(mode) {
      if(this.mode===mode) return;
      this.mode=mode; this.from=this.layers; this.to=layout(mode); this.changedAt=Date.now();
    },
    tracking() { return !!this.pose && Date.now()-this.seenAt<450; },
    paint() {
      const ctx=this.still?.getContext('2d') || this.ink, w=this.data.width,h=this.data.height;
      ctx.fillStyle='#000000'; ctx.fillRect(0,0,w,h);
      this.layers=interpolate(this.from,this.to,(Date.now()-this.changedAt)/400);
      if(this.tracking() && !this.aligning) drawModel(ctx,this.pose,this.layers,w,h,this.offset,this.fit);
      if(this.aligning) {
        const [tx,ty]=this.quick?[.5,.5]:targets[this.samples.length];
        const x=w*tx,y=h*ty;
        ctx.strokeStyle='#00ff00'; ctx.lineWidth=2; ctx.beginPath();
        ctx.moveTo(x-10,y); ctx.lineTo(x+10,y);
        ctx.moveTo(x,y-10); ctx.lineTo(x,y+10); ctx.stroke();
      }
      let status='';
      if(!this.tracking()) {
        if(this.cameraProblem) status=this.cameraProblem;
        else if(!this.frameCount) status=this.cameraStage+' '+Math.floor((Date.now()-this.frameStarted)/1000)+'초';
        else if(Date.now()-this.frameStarted>3500) status='프레임 멈춤 · '+this.frameCount;
        else if(this.range<18) status='카메라 영상 대비 낮음 · '+this.range;
        else status='마커 '+this.tagCount+'/4 · 프레임 '+this.frameCount+' · 폰을 정면으로';
      }
      const alignmentHint=this.aligning?(this.tracking()?(this.quick?'중앙 맞춤':'정렬 '+(this.samples.length+1)+'/4')+' · 십자를 겹치고 같은 방향으로 쓸기':'정렬 대기 · 폰 마커를 바라보세요'):'';
      const hint=Date.now()<this.noticeUntil?this.notice:alignmentHint || status;
      const textHint=this.still?'':hint;
      if(textHint!==this.data.hint) this.setData({hint:textHint});
      if(this.still) {
        const still=this.still; this.still=null;
        try {
          if(hint) { ctx.fillStyle='#00ff00'; ctx.font='19px sans-serif'; ctx.fillText(hint,16,32); }
          this.ink.drawImage(still,0,0);
          this.savePhoto(still).then(()=>this.tell('사진 1장 저장 완료')).catch(e=>this.tell('사진 저장 실패 '+(e?.name || '')));
        } catch(e) { this.tell('사진 오류 '+(e?.name || '')); }
      }
      this.ink.flush();
    },
    tell(message) { this.notice=message; this.noticeUntil=Date.now()+2500; },
    read() {
      return {mode:this.mode,tracking:this.tracking(),bottomToTop:['케이스','메인 기판','배터리','디스플레이']};
    },
    align() {
      if(!this.aligning) { this.quick=!(Date.now()<this.preciseUntil); this.samples=[]; this.aligning=true; this.noticeUntil=0; return; }
      if(!this.tracking()) { this.tell('폰을 중앙에 놓고 다시 맞추세요'); return; }
      const [u,v]=project(this.pose,0,0,0);
      if(this.quick) {
        this.fit=centreFit(this.fit,u,v,this.data.width,this.data.height);
        try { wx.setStorageSync('foldAlignment4',this.fit); } catch {}
        this.aligning=false; this.preciseUntil=Date.now()+2500;
        this.tell('중앙 저장됨'); return;
      }
      this.samples.push([u,v]);
      if(this.samples.length<targets.length) return;
      this.aligning=false;
      const fit=fitAlignment(this.samples);
      if(!fit) { this.tell('점들이 너무 가깝습니다 · 정렬을 다시 시작하세요'); return; }
      this.fit=fit;
      try { wx.setStorageSync('foldAlignment4',fit); } catch {}
      this.tell('네 점 정렬 저장됨');
    },
    async toggleVoice() {
      if(!configuration.backendURL) { await this.confirmPhoto(); return; }
      if(this.voice) { await this.stopVoice(); return; }
      let voice;
      try {
        const backend=createHttpVoiceBackend({baseURL:configuration.backendURL,authorization:configuration.authorization,allowPrivateHttp:true});
        voice=createAgoraVoiceSession({backend,timeout:45000,microphoneMode:'full-duplex',
          ...(configuration.localTools?{tools:assemblyTools(m=>this.change(m),()=>this.read())}:{})});
        this.voice=voice; this.tell('음성 연결 중');
        await voice.start();
        if(this.voice===voice) this.tell('조립 가이드 연결됨');
      } catch {
        if(this.voice===voice) { await this.stopVoice(); this.tell('음성 연결 실패 · 서버 설정 확인'); }
      }
    },
    async savePhoto(display) {
      const w=this.data.width,h=this.data.height;
      const photo=new Canvas(2*w,h+32),c=photo.getContext('2d');
      c.fillStyle='#000000'; c.fillRect(0,0,2*w,h+32);
      if(this.buffer) {
        const k=Math.min(w/this.bufW,h/this.bufH),bw=this.bufW*k,bh=this.bufH*k;
        c.drawImage(this.buffer,(w-bw)/2,32+(h-bh)/2,bw,bh);
      }
      c.drawImage(display,w,32,w,h);
      c.fillStyle='#ffffff'; c.font='18px sans-serif'; c.fillText('CAMERA',10,24); c.fillText('HUD',w+10,24);
      const blob=await photo.convertToBlob({type:'image/png'});
      const id='fold-photo-'+Date.now();
      await navigator.mediaLibrary.save(blob,{filename:id+'.png',idempotencyKey:id});
    },
    async confirmPhoto() {
      if(this.still || this.photoBusy) return;
      if(!this.confirmUntil || Date.now()>this.confirmUntil) {
        this.confirmUntil=Date.now()+5000;
        this.tell('사진 한 장 · 확인하려면 한 번 더 탭');
        return;
      }
      this.photoBusy=true; this.confirmUntil=0;
      const generation=this.generation;
      try {
        const permission=await navigator.mediaLibrary.requestAuthorization('add','image');
        if(this.generation!==generation) return;
        if(permission!=='granted' && permission!=='limited') { this.tell('앨범에 추가 권한을 허용하세요'); return; }
        this.noticeUntil=0; this.still=new Canvas(this.data.width,this.data.height);
      } catch(e) { this.tell('캡처 준비 오류 '+(e?.name || '')); }
      finally { this.photoBusy=false; }
    },
    async stopVoice() {
      const voice=this.voice; this.voice=null;
      try { await voice?.stop(); } catch {}
    },
    onKeyUp(event) {
      if(this.hidden) return;
      if(event.code==='Enter') { event.preventDefault(); this.toggleVoice(); }
      if(event.code==='ArrowUp') { event.preventDefault(); this.align(); }
      if(event.code==='ArrowDown') {
        event.preventDefault(); this.change(modes[(modes.indexOf(this.mode)+1)%modes.length]);
      }
    },
    release() {
      this.generation++; this.active=false;
      if(this.timer!=null) clearInterval(this.timer);
      if(this.next!=null) clearTimeout(this.next);
      this.timer=null; this.next=null; this.aligning=false;
      this.still=null; this.confirmUntil=0; this.preciseUntil=0;
      this.stream?.getTracks().forEach(t=>t.stop()); this.stream=null; this.camera=null;
      this.buffer=null; this.pixels=null; this.pose=null;
      this.stopVoice();
    }
  };
</script>
<page>
  <view class="stage">
    <canvas id="assembly" width="{{width}}" height="{{height}}"></canvas>
    <text class="hint">{{hint}}</text>
  </view>
</page>
<style>
  .stage { width: 100%; height: 100%; background-color: #000000; }
  .hint { position: absolute; left: 16px; top: 12px; color: #00ff00; font-size: 19px; }
</style>
