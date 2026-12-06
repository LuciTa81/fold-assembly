package dev.markerassembly.tests;

import android.content.Context;
import dev.markerassembly.glasses.AssemblyView;
import dev.markerassembly.glasses.BoardTracker;
import dev.markerassembly.glasses.Pose;
import dev.markerassembly.glasses.MeshProjection;
import dev.markerassembly.glasses.MeshProjectionKt;
import dev.markerassembly.glasses.DepthAlignment;
import dev.markerassembly.glasses.CentreSample;
import android.graphics.PointF;
import dev.markerassembly.HandsetScene;
import java.lang.reflect.Field;
import java.util.Locale;
import org.opencv.core.*;
import org.opencv.imgproc.Imgproc;
import org.opencv.objdetect.Objdetect;

/** A known, elevated point on a stationary board under changing visibility, then a real step. */
final class StabilityChecks {
    private static Mat board(int bank, int mask) {
        Mat out = new Mat(400,400,CvType.CV_8UC1,new Scalar(44));
        int armStep=HandsetScene.Companion.getArmSteps().indexOf(HandsetScene.Companion.forBank(bank));
        if(bank==HandsetScene.ARM_OPEN.getBank()) armStep=5;
        for (int i=0; i<(armStep>=0 ? 8 : 4); i++) {
            if ((mask & (1 << (i%4)))==0) continue;
            int j=i%4, sx=(j==0 || j==3)?-1:1, sy=j<2?-1:1;
            int x=200+sx*(i<4?136:146), y=200+sy*(i<4?136:48), half=i<4?41:28;
            Imgproc.rectangle(out,new Point(x-half-6,y-half-6),new Point(x+half+5,y+half+5),new Scalar(248),-1);
            Mat code=new Mat(), dst=out.submat(new Rect(x-half,y-half,half*2,half*2));
            Objdetect.generateImageMarker(Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_250),
                    i<4?bank*4+j:224+armStep*4+j,half*2,code);
            code.copyTo(dst); code.release(); dst.release();
        }
        return out;
    }
    private static String trial(Context context,int bank,double pitch) throws Exception {
        AssemblyView view=new AssemblyView(context);
        Field stored=AssemblyView.class.getDeclaredField("pose");
        stored.setAccessible(true);
        int[] masks={15,3,6,12,9,11};
        Mat[] boards=new Mat[masks.length];
        for(int i=0;i<boards.length;i++) boards[i]=board(bank,masks[i]);
        MatOfPoint2f texture=new MatOfPoint2f(new Point(-.5,-.5),new Point(399.5,-.5),new Point(399.5,399.5),new Point(-.5,399.5));
        BoardTracker tracker=new BoardTracker();
        Mat image=new Mat();
        MatOfPoint2f dest=new MatOfPoint2f();
        double sx=0,sy=0,sq=0,initialX=0,slowOrigin=0,slowTravel=0;
        int count=0,measured=0,reach=-1,tiltReach=-1;
        try {
            for (int i=0;i<192;i++) {
                double angle=i<132?pitch:pitch+.26;
                double step=i<104?0:.19+Math.max(0,i-155)*.0025, c=Math.cos(angle),s=Math.sin(angle);
                Point[] quad=new Point[4];
                for (int j=0;j<4;j++) {
                    double x=(j==0 || j==3)?-.5:.5, y=j<2?-.5:.5, d=3.35+y*s;
                    // Independent subpixel edge motion approximates sampling and small detection errors.
                    quad[j]=new Point(239.5+480*(x+step)/d+.55*Math.sin(.71*i+2*j),
                                      199.5+480*y*c/d+.55*Math.cos(.53*i+1.7*j));
                }
                dest.fromArray(quad);
                Mat warp=Imgproc.getPerspectiveTransform(texture,dest);
                try {
                    Imgproc.warpPerspective(boards[i<10 || i>=104?0:(i/3)%masks.length],image,warp,
                            new Size(480,400),Imgproc.INTER_LINEAR,Core.BORDER_CONSTANT,new Scalar(44));
                } finally {warp.release();}
                Imgproc.GaussianBlur(image,image,new Size(3,3),.55);
                Pose raw=tracker.estimate(image,480,1000+33L*i);
                if(raw!=null)measured++;
                view.update(raw,1000+33L*i);
                Pose p=(Pose)stored.get(view);
                if(p==null)continue;
                double[] r=p.getR(),t=p.getT();
                double z=-.70, d=t[2]+r[8]*z;
                double x=665*(t[0]+r[2]*z)/d, y=665*(t[1]+r[5]*z)/d;
                if(i>=14 && i<104){sx+=x;sy+=y;sq+=x*x+y*y;count++;initialX=sx/count;}
                if(i>=104 && i<132 && reach<0 && x-initialX>=.90*665*.19/(3.35+c*z)) reach=(i-104)*33;
                if(i>=132 && tiltReach<0 && Math.atan2(r[7],r[8])>=pitch+.26*.90) tiltReach=(i-132)*33;
                if(i==155)slowOrigin=x;
                if(i==191)slowTravel=x-slowOrigin;
            }
        } finally {for(Mat m:boards)m.release();tracker.close();texture.release();dest.release();image.release();}
        if(count<85 || measured<177 || reach<0 || tiltReach<0 || slowTravel<12) throw new AssertionError("unstable test acquisition "+bank+" "+count+"/"+measured+" lag="+reach+" tilt="+tiltReach+" slow="+slowTravel);
        double rms=Math.sqrt(Math.max(0,sq/count-(sx*sx+sy*sy)/(count*count)));
        double jitterLimit=(pitch<.3)?2.0:1.25;
        if(rms>jitterLimit || reach>198 || tiltReach>231) throw new AssertionError(
                "pose regression for bank "+bank+": "+rms+"px, pan "+reach+"ms, tilt "+tiltReach+"ms");
        return String.format(Locale.ROOT,"bank%d=%.3fpx/pan%dms/tilt%dms",bank,rms,reach,tiltReach);
    }
    static String run(Context ctx) throws Exception {
        checkProjection(ctx);
        String primary=trial(ctx,14,.23)+" "+trial(ctx,38,.80)+" "+trial(ctx,33,.48);
        for(HandsetScene scene:HandsetScene.values()) {
            int bank=scene.getBank();
            if(bank!=14 && bank!=38 && bank!=33) trial(ctx,bank,.80);
        }
        return primary+"; all "+HandsetScene.values().length+" model boards passed";
    }
    private static void checkProjection(Context ctx) throws Exception {
        AssemblyView view=new AssemblyView(ctx); view.layout(0,0,480,640);
        double c=Math.cos(.61),s=Math.sin(.61);
        Pose p=new Pose(new double[]{c,0,s,0,1,0,-s,0,c},new double[]{.21,-.11,3.2},4,38,null);
        java.util.List<Double> affine=java.util.Arrays.asList(2.88,-.019,-.074,2.08,.156,.103);
        DepthAlignment fit=DepthAlignment.Companion.fit(new CentreSample(2,-.1,-.05),new CentreSample(4,-.02,.01));
        java.lang.reflect.Method orig=AssemblyView.class.getDeclaredMethod("project",Pose.class,double.class,double.class,double.class,double.class,double.class);
        orig.setAccessible(true);
        for(boolean calibrated:new boolean[]{false,true}) {
            for(String name:new String[]{"alignment","depthAlignment","eyeX","eyeY"}) {
                Field f=AssemblyView.class.getDeclaredField(name);f.setAccessible(true);
                if(name.equals("alignment"))f.set(view,calibrated?affine:null);
                else if(name.equals("depthAlignment"))f.set(view,fit);
                else f.setDouble(view, name.equals("eyeX")?.09:-.04);
            }
            MeshProjection cached=MeshProjectionKt.meshProjection(p,480,640,1.4,-.56,-.56,.60,null,calibrated?affine:null,fit,.09,-.04);
            for(double x:new double[]{-.3,0,.27})for(double z:new double[]{-.06,.02,.32}){
                PointF old=(PointF)orig.invoke(view,p,x*1.4,-.18*1.4,-.56-z*1.4,.60,-.56);
                PointF fast=cached.map(x,-.18,z);
                if(Math.hypot(old.x-fast.x,old.y-fast.y)>.001)throw new AssertionError("calibration changed");
            }
        }
    }
}
