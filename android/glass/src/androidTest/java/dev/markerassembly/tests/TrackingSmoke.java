package dev.markerassembly.tests;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PointF;
import android.os.SystemClock;
import dev.markerassembly.glasses.AssemblyView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.HashSet;
import dev.markerassembly.glasses.BoardTracker;
import dev.markerassembly.glasses.Pose;
import dev.markerassembly.glasses.Specimens;
import org.opencv.android.OpenCVLoader;
import org.opencv.core.*;
import org.opencv.objdetect.Dictionary;
import org.opencv.objdetect.Objdetect;
import org.opencv.imgproc.Imgproc;

public class TrackingSmoke extends Instrumentation {
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }

    static Mat frame(int firstTag,int dx) {
        Mat image=new Mat(400,480,CvType.CV_8UC1,new Scalar(40));
        Dictionary dict=Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_250);
        for(int i=0;i<4;i++) {
            int x=240+dx+(i==0 || i==3 ? -82 : 82), y=200+(i<2 ? -82 : 82);
            Imgproc.rectangle(image,new Point(x-32,y-32),new Point(x+31,y+31),new Scalar(255),-1);
            Mat marker=new Mat(), dst=image.submat(new Rect(x-24,y-24,48,48));
            Objdetect.generateImageMarker(dict,firstTag+i,48,marker);
            marker.copyTo(dst); marker.release(); dst.release();
        }
        return image;
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            check(OpenCVLoader.initLocal(),"OpenCV load");
            BoardTracker tracker=new BoardTracker();
            Mat visible=frame(4,0), altered=frame(40,5), next=frame(8,7);
            Mat blank=new Mat(400,480,CvType.CV_8UC1,new Scalar(40));
            try {
                Pose first=tracker.estimate(visible,440,1000);
                check(first!=null && first.getTags()==4,"read four small tags");
                Pose bridge=tracker.estimate(altered,440,1066);
                check(bridge!=null && bridge.getTags()==0 && bridge.getBank()==1 && bridge.getControl()==null,"bridge briefly lost IDs");
                double deltaPx=440*(bridge.getT()[0]/bridge.getT()[2]-first.getT()[0]/first.getT()[2]);
                check(Math.abs(deltaPx-5)<1.25,"follow actual shift: "+deltaPx);
                check(tracker.estimate(blank,440,1099)==null,"reject featureless frame");
                check(tracker.estimate(altered,440,1221)==null,"expire optical reference");
                Pose switched=tracker.estimate(next,440,1300);
                check(switched!=null && switched.getBank()==2 && switched.getTags()==4,"reacquire new scene");
                result.putString("stream","PASS: 4 small markers, five-pixel shift, blank rejection, timeout and scene change");
            } finally { visible.release(); altered.release(); next.release(); blank.release(); tracker.close(); }
            for(int bank:new int[]{14,16,17,18,19,21,25,30,31,32,33,35,36,37,38,39}) {
                BoardTracker probe=new BoardTracker();
                Mat board=frame(bank*4,0);
                try {
                    Pose p=probe.estimate(board,440,1600);
                    check(p!=null && p.getBank()==bank && p.getTags()==4,"new scene bank "+bank);
                } finally {board.release();probe.close();}
            }
            checkOccludedArm();
            checkFrameStart();
            checkDemoContinuity();
            renderSamples();
            checkModelTurns();
            checkSeatedWhale();
            String hand=dev.markerassembly.glasses.HandGestureChecks.run(getTargetContext(),getContext());
            result.putString("stream",result.getString("stream")+"; stability "+StabilityChecks.run(getTargetContext()));
            result.putString("stream",result.getString("stream")+"; gallery, dimensions, turns, photo-matched whale; "+hand);
            finish(Activity.RESULT_OK,result);
        } catch(Throwable e) {
            result.putString("stream","FAIL: "+android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED,result);
        }
    }
    private static Mat armTags(int shift, int... codes) {
        Mat im=new Mat(400,480,CvType.CV_8UC1,new Scalar(40));
        Dictionary dict=Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_250);
        for(int code:codes) {
            boolean aux=code>=224;
            int corner=aux?code-224:code-100;
            int x=240+shift+(corner==0||corner==3?-1:1)*(aux?91:85);
            int y=200+(corner<2?-1:1)*(aux?30:85);
            int half=aux?18:25;
            Imgproc.rectangle(im,new Point(x-half-5,y-half-5),new Point(x+half+4,y+half+4),new Scalar(255),-1);
            Mat marker=new Mat(),dst=im.submat(new Rect(x-half,y-half,half*2,half*2));
            Objdetect.generateImageMarker(dict,code,half*2,marker);
            marker.copyTo(dst); marker.release(); dst.release();
        }
        return im;
    }
    private void checkOccludedArm() {
        BoardTracker tracker=new BoardTracker();
        Mat both=armTags(0,224,226), one=armTags(6,224), mixed=armTags(0,100,226);
        try {
            check(tracker.estimate(one,440,500)==null,"one marker cannot acquire a new arm");
            Pose first=tracker.estimate(both,440,1000);
            check(first!=null && first.getTags()==2 && first.getBank()==25,"recover using two auxiliary markers");
            Pose covered=tracker.estimate(one,440,1650);
            check(covered!=null && covered.getTags()==1 && covered.getControl()==null,"track one marker during hand occlusion");
            double shift=440*(covered.getT()[0]/covered.getT()[2]-first.getT()[0]/first.getT()[2]);
            check(Math.abs(shift-6)<1.5,"one marker follows board shift "+shift);
            check(tracker.estimate(one,440,2200)==null,"expire one-marker pose");
            Pose reacquired=tracker.estimate(mixed,440,2300);
            check(reacquired!=null && reacquired.getTags()==2,"normal and auxiliary markers reacquire together");
        } finally { both.release(); one.release(); mixed.release(); tracker.close(); }
    }
    private void checkFrameStart() {
        BoardTracker tracker=new BoardTracker();
        Mat side=armTags(0,224,226);
        Dictionary dictionary=Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_250);
        for(int i:new int[]{0,2}) {
            int x=i==0?149:331,y=i==0?170:230;
            Mat code=new Mat(),dst=side.submat(new Rect(x-18,y-18,36,36));
            Objdetect.generateImageMarker(dictionary,48+i,36,code);
            code.copyTo(dst); dst.release(); code.release();
        }
        try {
            Pose acquired=tracker.estimate(side,440,1000);
            check(acquired!=null && acquired.getBank()==14 && acquired.getTags()==2,"acquire smartphone step 1 with only two side tags");
        } finally {side.release();tracker.close();}
    }
    private void checkModelTurns() throws Exception {
        AssemblyView view=new AssemblyView(getTargetContext());
        view.layout(0,0,480,640);
        Bitmap black=Bitmap.createBitmap(480,640,Bitmap.Config.ARGB_8888); black.eraseColor(Color.BLACK);
        double[] r=boardRotation(.42,.12);
        long now=SystemClock.elapsedRealtime();
        try {
            for(dev.markerassembly.HandsetScene scene:dev.markerassembly.HandsetScene.values()) {
                int bank=scene.getBank();
                Pose p=new Pose(r,new double[]{0,.03,3.7},4,bank,null);
                view.setScene(scene.getKey()); view.update(p,now); view.inspectBoard(bank,164);
                Bitmap first=view.photo(black,p,500,now+2500);
                for(int turns:new int[]{1,3,0}) {
                    view.inspectBoard(bank,164+turns*15);
                    Bitmap changed=view.photo(black,p,500,now+2500);
                    check(first.sameAs(changed)==(turns==0),scene.getKey()+" rendered turn "+turns);
                    changed.recycle();
                }
                first.recycle();
            }
        } finally {black.recycle();}
    }
    private void checkDemoContinuity() throws Exception {
        BoardTracker tracker=new BoardTracker();
        Mat board=frame(56,0), tile=new Mat(), region=board.submat(new Rect(222,182,36,36));
        try {
            Imgproc.rectangle(board,new Point(214,174),new Point(265,225),new Scalar(255),-1);
            Objdetect.generateImageMarker(Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_250),189,36,tile);
            tile.copyTo(region);
            Pose p=tracker.estimate(board,440,1000);
            check(p!=null && p.getInspection()==null,"unrelated marker enabled landscape dimensions");
            for(int x:new int[]{152,328}) {
                Imgproc.rectangle(board,new Point(x-23,152),new Point(x+22,197),new Scalar(255),-1);
                Mat slot=board.submat(new Rect(x-18,157,36,36));
                tile.copyTo(slot);slot.release();
            }
            p=tracker.estimate(board,440,1060);
            check(p!=null && Integer.valueOf(189).equals(p.getInspection()),"missed real paired inspection command");
        } finally { region.release();tile.release();board.release();tracker.close(); }
        AssemblyView view=new AssemblyView(getTargetContext());
        view.layout(0,0,480,640);view.setScene("step1");view.setHint("");
        Bitmap image=Bitmap.createBitmap(480,640,Bitmap.Config.ARGB_8888);
        try {
            long now=SystemClock.elapsedRealtime();
            Pose pose=new Pose(boardRotation(.42,.0),new double[]{0,.0,3.6},4,14,null);
            view.update(pose,now-15000);
            SystemClock.sleep(450);
            view.update(null,now);
            for(dev.markerassembly.HandsetScene scene:dev.markerassembly.HandsetScene.values()) {
                String key=scene.getKey();
                view.setScene(key);view.draw(new Canvas(image));
                int pixels=0;
                for(int y=8;y<600;y+=2) for(int x=0;x<480;x+=2)
                    if(Color.green(image.getPixel(x,y))>40) pixels++;
                check(pixels>30,"model vanished after a 15 s occlusion: "+key+" samples="+pixels);
            }
            java.lang.reflect.Method shown=AssemblyView.class.getDeclaredMethod("presentedPose",long.class);
            shown.setAccessible(true);
            long back=SystemClock.elapsedRealtime();
            Pose reacquired=new Pose(boardRotation(.5,.1),new double[]{.4,.1,3.6},4,14,null);
            view.update(reacquired,back);
            double first=((Pose)shown.invoke(view,back)).getT()[0];
            double middle=((Pose)shown.invoke(view,back+210)).getT()[0];
            double last=((Pose)shown.invoke(view,back+430)).getT()[0];
            check(first<.03 && middle>.12 && middle<.28 && Math.abs(last-.4)<.01,"reacquisition snapped or failed to converge");
        } finally { image.recycle(); }
    }
    private static double[] boardRotation(double pitch, double roll) {
        double c=Math.cos(pitch), s=Math.sin(pitch), h=Math.cos(roll), v=Math.sin(roll);
        return new double[]{h,-v*c,v*s, v,h*c,-h*s, 0,s,c};
    }
    private static Bitmap whaleAt(Specimens model,double[] r,int tags) {
        Bitmap image=Bitmap.createBitmap(420,260,Bitmap.Config.ARGB_8888);
        Pose pose=new Pose(r,new double[]{0,0,3.1},tags,14,null);
        model.draw(new Canvas(image),"mosi",600,false,pose,0,(x,y,z) -> new PointF(
                (float)(210 + 495*(r[0]*x+r[1]*y-r[2]*z)),
                (float)(130 + 495*(r[3]*x+r[4]*y-r[5]*z))));
        return image;
    }
    private static double difference(Bitmap a,Bitmap b) {
        long error=0, total=0;
        for(int y=0;y<a.getHeight();y++) for(int x=0;x<a.getWidth();x++) {
            int ga=Color.green(a.getPixel(x,y)), gb=Color.green(b.getPixel(x,y));
            error+=Math.abs(ga-gb); total+=Math.max(ga,gb);
        }
        check(total>50_000,"visible textured whale");
        return (double)error/total;
    }
    private void checkSeatedWhale() throws Exception {
        Specimens model=new Specimens(getTargetContext().getAssets());
        double[] upright=boardRotation(0,0);
        double[] seated=boardRotation(Math.toRadians(-55),Math.toRadians(16));
        model.select("mosi",0);
        Bitmap front=whaleAt(model,upright,4);
        Bitmap tilted=whaleAt(model,seated,4);
        check(difference(front,tilted)>.15,"pose remains anchored when board turns");
        model.select("arm1",0);
        model.select("mosi",0);
        whaleAt(model,upright,0).recycle();
        Bitmap seatedEntry=whaleAt(model,seated,4);
        check(difference(front,seatedEntry)<.015,"same side profile at a seated pitch and roll");
        try(FileOutputStream out=new FileOutputStream(new File(getTargetContext().getFilesDir(),"preview-mosi-seated.png"))) {
            seatedEntry.compress(Bitmap.CompressFormat.PNG,100,out);
        }
        front.recycle(); tilted.recycle(); seatedEntry.recycle();

        // Verify the fitted reference pose against the actual source frame,
        // also when the elevated animal is off the optical axis.
        double height=.86;
        Pose offCentre=new Pose(seated,new double[]{-.14,.15,3.1},4,14,null);
        double[] ray=new double[3];
        for(int i=0;i<3;i++) ray[i]=offCentre.getT()[i]-seated[3*i+2]*height;
        double length=Math.sqrt(ray[0]*ray[0]+ray[1]*ray[1]+ray[2]*ray[2]);
        model.select("mosi",0);
        try(java.io.DataInputStream mesh=new java.io.DataInputStream(
                new java.io.BufferedInputStream(getTargetContext().getAssets().open("mosi.rkm")))) {
            mesh.readInt();
            int count=mesh.readInt(), triangles=mesh.readInt();
            int skip=8+9*count+6*triangles+12*count*3*4;
            while(skip>0) {int used=mesh.skipBytes(skip); check(used>0,"mesh layout"); skip-=used;}
            int[] sampled={0};
            model.draw(new Canvas(),"mosi",0,false,offCentre,-height,(x,y,z) -> {
                try {
                    double sourceX=mesh.readFloat();
                    double bakedY=mesh.readFloat(), bakedZ=mesh.readFloat();
                    double roll=Math.toRadians(30)-.46, yaw=Math.toRadians(28);
                    double rolled=-bakedY*Math.sin(roll)+bakedZ*Math.cos(roll);
                    double toward=sourceX*Math.sin(yaw)+rolled*Math.cos(yaw);
                    double depth=0;
                    for(int i=0;i<3;i++) depth+=ray[i]*(seated[3*i]*x+seated[3*i+1]*y-seated[3*i+2]*z);
                    check(Math.abs(depth/length+toward)<1e-5,"reference pose at elevated off-centre anchor");
                    sampled[0]++;
                    return null;
                } catch(java.io.IOException e) {throw new AssertionError(e);}
            });
            check(sampled[0]==count,"all swim vertices checked");
        }
    }
    private void renderSamples() throws Exception {
        // Synthetic board and black frame. Runs the same projection and artwork as a composite still.
        final AssemblyView[] target=new AssemblyView[1];
        runOnMainSync(() -> {target[0]=new AssemblyView(getTargetContext());target[0].layout(0,0,480,640);});
        Bitmap base=Bitmap.createBitmap(480,640,Bitmap.Config.ARGB_8888);
        base.eraseColor(Color.BLACK);
        double a=-.47,b=.22,ca=Math.cos(a),sa=Math.sin(a),cb=Math.cos(b),sb=Math.sin(b);
        Pose pose=new Pose(new double[]{cb,sb*sa,sb*ca,0,ca,-sa,-sb,cb*sa,cb*ca},
                new double[]{0,.15,3.1},4,14,null);
        long at=SystemClock.elapsedRealtime()+3000;
        target[0].update(pose,at-900);
        HashSet<Integer> unique=new HashSet<>();
        for(String key:new String[]{"step1","step2","step3","step4","step5","exploded","fish","fish-swim",
                "arm1","arm2","arm3","arm4","arm5","arm-open","mosi","mosi-swim","phoenix","phoenix-swim","eagle","eagle-swim","tokyo","tokyo-swim"}) {
            String scene=key.replace("-swim","");
            target[0].setScene(scene);
            Pose seen = scene.equals("phoenix") ? new Pose(pose.getR(),pose.getT(),4,38,null) : pose;
            Bitmap image=target[0].photo(base,seen,665,at+(key.endsWith("-swim")?630:0));
            int[] pixels=new int[image.getWidth()*image.getHeight()];
            image.getPixels(pixels,0,image.getWidth(),0,0,image.getWidth(),image.getHeight());
            int lit=0;
            for(int pixel:pixels) if(Color.green(pixel)>52) lit++;
            check(lit>200 && unique.add(java.util.Arrays.hashCode(pixels)),"different visible artwork "+key);
            try(FileOutputStream out=new FileOutputStream(new File(getTargetContext().getFilesDir(),"preview-"+key+".png"))) {
                image.compress(Bitmap.CompressFormat.PNG,100,out);
            }
            image.recycle();
        }
        target[0].setScene("step4");
        Bitmap plain=target[0].photo(base,pose,665,at);
        target[0].inspect(172); // part, step 4, zero turns
        Bitmap measured=target[0].photo(base,pose,665,at);
        check(!plain.sameAs(measured),"dimension line on lens layer");
        target[0].inspect(187);
        Bitmap turned=target[0].photo(base,pose,665,at);
        check(!measured.sameAs(turned),"clockwise inspection");
        target[0].inspect(172);
        Bitmap restored=target[0].photo(base,pose,665,at);
        check(measured.sameAs(restored),"counterclockwise restores the dimensioned assembly");
        try(FileOutputStream out=new FileOutputStream(new File(getTargetContext().getFilesDir(),"preview-phone-dimension.png"))) {
            turned.compress(Bitmap.CompressFormat.PNG,100,out);
        }
        plain.recycle(); measured.recycle(); turned.recycle(); restored.recycle();
        target[0].setScene("arm5");
        long steady=SystemClock.elapsedRealtime()+1500;
        Bitmap armBefore=target[0].photo(base,pose,665,steady);
        check(target[0].turnArm(33,Math.PI/4),"apply a pinch to the complete arm");
        Bitmap armAfter=target[0].photo(base,pose,665,steady);
        check(!armBefore.sameAs(armAfter),"a pinch changes the rendered robot at the same instant");
        check(target[0].stepArm(false),"manual opposite turn");
        Bitmap armRestored=target[0].photo(base,pose,665,steady);
        check(armBefore.sameAs(armRestored),"opposite turn restores the complete arm");
        armBefore.recycle(); armAfter.recycle(); armRestored.recycle();
        // Look beyond the target viewport as well, to catch an entire gripper
        // disappearing above the frame without touching the top row.
        Bitmap overscan=Bitmap.createBitmap(800,960,Bitmap.Config.ARGB_8888);
        for(String key:new String[]{"arm5","arm-open"}) {
            target[0].setScene(key);
            long entered=SystemClock.elapsedRealtime();
            for(int pitch:new int[]{0,-27,-55}) {
                Pose angle=new Pose(boardRotation(Math.toRadians(pitch),0),new double[]{0,.15,3.1},4,14,null);
                Bitmap robot=target[0].photo(overscan,angle,665,entered+1200);
                int[] row=new int[robot.getWidth()];
                for(int y=0;y<robot.getHeight();y++) {
                    robot.getPixels(row,0,row.length,0,y,row.length,1);
                    for(int x=0;x<row.length;x++) {
                        if ((x<162 || x>=638 || y<162 || y>=798) && Color.green(row[x])>15)
                            throw new AssertionError("cropped "+key+" at pitch "+pitch+" ("+x+","+y+")");
                    }
                }
                robot.recycle();
            }
        }
        target[0].setHeight(9);
        target[0].setScene("mosi");
        Pose seated=new Pose(boardRotation(Math.toRadians(-55),Math.toRadians(16)),new double[]{-.14,.15,3.1},4,14,null);
        long entry=SystemClock.elapsedRealtime();
        target[0].update(seated,entry);
        Bitmap raised=target[0].photo(base,seated,665,entry+900);
        try(FileOutputStream out=new FileOutputStream(new File(getTargetContext().getFilesDir(),"preview-mosi-raised-side.png"))) {
            raised.compress(Bitmap.CompressFormat.PNG,100,out);
        }
        raised.recycle();
        for(String key:new String[]{"phoenix","tokyo"}) {
            final int bank=key.equals("phoenix")?38:37;
            Pose marker=new Pose(seated.getR(),seated.getT(),4,bank,null);
            target[0].setScene(key);
            long firstSeen=SystemClock.elapsedRealtime()+3000;
            Bitmap first=target[0].photo(base,marker,665,firstSeen);
            try(FileOutputStream out=new FileOutputStream(new File(getTargetContext().getFilesDir(),"preview-"+key+"-seated.png"))) {
                first.compress(Bitmap.CompressFormat.PNG,100,out);
            }
            if(key.equals("phoenix")) {
                target[0].setScene("assembled"); target[0].setScene(key);
                Bitmap reacquired=target[0].photo(base,marker,665,firstSeen+6700);
                check(first.sameAs(reacquired),"identical phoenix entry pose after waiting for the first marker");
                reacquired.recycle();
            }
            first.recycle();
        }
        overscan.recycle(); base.recycle();
    }
}
