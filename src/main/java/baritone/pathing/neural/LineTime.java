/*
 * Soprano movement laboratory, LGPL-3.0-or-later.
 */
package baritone.pathing.neural;

import java.util.Arrays;

/**
 * Estimate the cost of a local route in ticks. Train on measured movement
 * through the complete line, including lost momentum at ledges and turns.
 * No coordinates, compass directions, or generator IDs enter the network.
 */
public final class LineTime {
    public static final int SCHEMA=46, INPUTS=192, OUTPUTS=3;
    private final float[] features=new float[INPUTS];

    public float[] observe(Guide g, Body b, MotionWorld world) {
        float[] a=features;
        Arrays.fill(a,0);
        int last=g.last();
        double dx=g.x(last)-g.x(0),dz=g.z(last)-g.z(0);
        double straight=Math.max(0.01,Math.hypot(dx,dz)), length=g.length();
        double speed=Math.max(0.01,b.speed(b.canSprint()));
        a[0]=(float)(length/48);
        a[1]=(float)(straight/48);
        a[2]=(float)((length-straight)/16);
        a[3]=(float)((g.y(last)-g.y(0))/3);
        a[4]=(float)((b.walkSpeed-0.1)*10);
        a[5]=b.canSprint()?1:0;
        a[6]=(float)(4*(b.vx*dx+b.vz*dz)/straight);
        a[7]=(float)(4*Math.abs(b.vx*dz-b.vz*dx)/straight);
        a[8]=(float)(length/(speed*480));
        a[9]=(float)(b.jumpBoost/2.0);
        double prevX=0,prevZ=0,at=0,bend=0,hard=0,widest=0;
        double firstRise=length,firstDrop=length,prevRise=-64,prevDrop=-64,after=length;
        double maxFlat=0,flat=0,earliestTurn=length,latestTurn=0;
        double minH=0,maxH=0,running=0,downhill=0,maxRise=0,maxDrop=0,maxAscent=0,maxDescent=0;
        int changes=0,zigzags=0;
        double lastTurn=0,previousHeight=0;
        int rises=0,drops=0,cluster=0,edges=0;
        for (int i=1;i<=last;i++) {
            double u=g.x(i)-g.x(i-1),v=g.z(i)-g.z(i-1),h=g.y(i)-g.y(i-1);
            double distance=Math.max(1e-6,Math.hypot(u,v));
            u/=distance;
            v/=distance;
            double turn=i>1 ? Math.max(0,1-u*prevX-v*prevZ) : 0;
            double cross=u*prevZ-v*prevX;
            // The same number of climbs can form a staircase or be
            // spread across a whole field. Keep the height profile,
            // heading changes and spacing of the first eight steps.
            double altitude=g.y(i)-g.y(0);
            int bin=(int)Math.min(15,16*(at+.5*distance)/Math.max(.01,length));
            shoulders(g,i,world,a,bin,turn);
            int p=64+4*bin;
            a[p]+=(float)(h*.333333);
            a[p+1]+=(float)(Math.abs(h)*.33);
            a[p+2]+=(float)(Math.sqrt(turn)*.5);
            a[p+3]+=(float)(altitude*distance*5/Math.max(.01,length));
            minH=Math.min(minH,altitude);
            maxH=Math.max(maxH,altitude);
            if (Math.abs(cross)>.08) {
                if (lastTurn*cross<0) zigzags++;
                lastTurn=cross;
            }
            if (Math.abs(h)>.5) {
                if (changes<8) {
                    a[36+changes*2]=(float)Math.min(1,(at+distance)/Math.max(1,length));
                    a[37+changes*2]=(float)h;
                }
                if (h>0) {
                    running+=h;
                    maxRise=Math.max(maxRise,running);
                    maxAscent=Math.max(maxAscent,previousHeight>0 ? 1/distance:0);
                    downhill=0;
                } else {
                    downhill-=h;
                    maxDrop=Math.max(maxDrop,downhill);
                    maxDescent=Math.max(maxDescent,previousHeight<0 ? 1/distance:0);
                    running=0;
                }
                changes++;
            }
            previousHeight=h;
            if (i==1) {
                a[10]=(float)((u*b.vx+v*b.vz)*4);
                a[11]=(float)(1-(u*dx+v*dz)/straight);
            }
            if (turn>0.01) {
                bend+=turn;
                hard=Math.max(hard,turn);
                earliestTurn=Math.min(earliestTurn,at);
                latestTurn=at;
                a[12]+=(float)(Math.sqrt(turn)*0.20);
            }
            double across=(g.x(i)-g.x(0))*dz-(g.z(i)-g.z(0))*dx;
            widest=Math.max(widest,Math.abs(across)/straight);
            at+=distance;
            if (Math.abs(h)>0.5) {
                if (h>0) {
                    rises++;
                    if (at-prevRise<5.5) cluster++;
                    if (at-prevDrop<3.6) edges++;
                    firstRise=Math.min(firstRise,at);
                    prevRise=at;
                    a[13]+=(float)(turn*0.25);
                } else {
                    drops++;
                    if (at-prevRise<3.6) edges++;
                    firstDrop=Math.min(firstDrop,at);
                    prevDrop=at;
                }
                after=length-at;
                flat=0;
            } else {
                flat+=distance;
                maxFlat=Math.max(maxFlat,flat);
            }
            prevX=u;
            prevZ=v;
        }
        a[14]=(float)(bend/4);
        a[15]=(float)hard;
        a[16]=(float)(widest/12);
        a[17]=(float)Math.min(1,earliestTurn/10);
        a[18]=(float)Math.min(1,(length-latestTurn)/10);
        a[19]=(float)(rises/6.0);
        a[20]=(float)(drops/6.0);
        a[21]=(float)(cluster/6.0);
        a[22]=(float)(edges/10.0);
        a[23]=(float)Math.min(1,firstRise/10);
        a[24]=(float)Math.min(1,firstDrop/10);
        a[25]=(float)Math.min(1,after/10);
        a[26]=(float)(maxFlat/48);
        a[27]=(float)((rises+drops)/length);
        a[28]=rises>0?1:0;
        a[29]=drops>0?1:0;
        a[30]=rises>1?1:0;
        a[31]=bend>0.1?1:0;
        a[32]=(float)(Math.min(8,Math.max(0,length-prevRise))/8);
        a[33]=(float)((rises+drops)/(speed*80));
        a[34]=(float)Math.min(1,firstRise/3);
        a[35]=(float)Math.min(1,firstDrop/3);
        a[52]=(float)(minH/3);
        a[53]=(float)(maxH/3);
        a[54]=(float)(maxRise/3);
        a[55]=(float)(maxDrop/3);
        a[56]=(float)maxAscent;
        a[57]=(float)maxDescent;
        a[58]=(float)zigzags/5;
        a[59]=(float)changes/10;
        a[60]=(float)Math.min(1,firstRise/5);
        a[61]=(float)Math.min(1,firstDrop/5);
        a[62]=(float)((firstRise-firstDrop)/Math.max(1,length));
        a[63]=(float)Math.min(1,(length-latestTurn)/3);
        return a;
    }

    // The center of a path can be flat while the player's foot meets
    // a raised block on the inside of the bend. Measure the space beside
    // the body along every leg, including a short cut through each turn.
    // The actual movement still needs a separate full collision check.
    private static void shoulders(Guide g, int i, MotionWorld world, float[] a, int bin, double turn) {
        double x=g.x(i-1), z=g.z(i-1), dx=g.x(i)-x, dz=g.z(i)-z;
        int top=(int)Math.max(g.y(i-1),g.y(i));
        double near=1, tall=1, low=1, cut=1;
        boolean level=g.y(i-1)==g.y(i);
        double midX=x,midZ=z;
        if (i>1 && turn>.005) {
            midX+=.45*(g.x(i-2)+g.x(i)-2*x);
            midZ+=.45*(g.z(i-2)+g.z(i)-2*z);
        }
        int left=(int)Math.floor(Math.min(x,g.x(i))-.96), right=(int)Math.floor(Math.max(x,g.x(i))+.96);
        int front=(int)Math.floor(Math.min(z,g.z(i))-.96), back=(int)Math.floor(Math.max(z,g.z(i))+.96);
        for (int ix=left;ix<=right;ix++) {
            for (int iz=front;iz<=back;iz++) {
                boolean rise=world.at(ix,top,iz)!=Material.AIR;
                if (!rise && (!level || world.at(ix,top-1,iz)==Material.STONE)) continue;
                double gap=1;
                for (int j=0;j<=4;j++) {
                    double t=j*.25;
                    gap=Math.min(gap,Math.max(Math.abs(x+t*dx-ix-.5),Math.abs(z+t*dz-iz-.5))-.5);
                }
                if (rise) {
                    near=Math.min(near,gap);
                    if (world.at(ix,top+1,iz)!=Material.AIR) tall=Math.min(tall,gap);
                    if (turn>.005) cut=Math.min(cut,Math.max(Math.abs(midX-ix-.5),Math.abs(midZ-iz-.5))-.5);
                } else low=Math.min(low,gap);
            }
        }
        // Worst clearance and time exposed to it, independent of route
        // length. The final 32 entries retain the order of tight sections.
        for (int j=0;j<4;j++) {
            double gap=switch (j) { case 0 -> near; case 1 -> tall; case 2 -> low; default -> cut; };
            int k=128+8*j;
            a[k]=Math.max(a[k],(float)(1-gap));
            if (gap<.33) a[k+1]+=.25f;
            if (gap<.46) a[k+2]+=.15f;
            if (gap<.54) a[k+3]+=.10f;
            if (gap<.72) a[k+4]+=.06f;
            if (gap<.91) a[k+5]+=.04f;
            if (gap<.55 && level) a[k+6]+=.1f;
            if (gap<.65) a[k+7]+=(float)Math.sqrt(turn);
        }
        a[160+bin]=Math.max(a[160+bin],(float)(1-near));
        a[176+bin]=Math.max(a[176+bin],(float)(1-Math.min(tall,cut)));
    }

    /** Scale the time target around a moving flat-ground reference. */
    public static double baseline(Guide g, Body b) {
        return g.length()/(b.speed(b.canSprint())*2.40);
    }

    public double estimate(Guide g,Body b,CadenceModel.Session actor,MotionWorld world) {
        float[] predicted=actor.logits(observe(g,b,world));
        double time=baseline(g,b)+24*predicted[0];
        double contact=Math.max(0,8*predicted[1]);
        // A route that fails to settle is charged the same 300-tick
        // penalty used for comparing completed simulation rollouts.
        double risk=1/(1+Math.exp(-predicted[2]));
        return time + 1.5*contact + 300*risk;
    }
}
