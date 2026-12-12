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
    public static final int SCHEMA=43, INPUTS=36, OUTPUTS=2;
    private final float[] features=new float[INPUTS];

    public float[] observe(Guide g, Body b) {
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
        int rises=0,drops=0,cluster=0,edges=0;
        for (int i=1;i<=last;i++) {
            double u=g.x(i)-g.x(i-1),v=g.z(i)-g.z(i-1),h=g.y(i)-g.y(i-1);
            double distance=Math.max(1e-6,Math.hypot(u,v));
            u/=distance;
            v/=distance;
            double turn=i>1 ? Math.max(0,1-u*prevX-v*prevZ) : 0;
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
        return a;
    }

    /** Scale the time target around a moving flat-ground reference. */
    public static double baseline(Guide g, Body b) {
        return g.length()/(b.speed(b.canSprint())*2.40);
    }

    public double estimate(Guide g,Body b,CadenceModel.Session actor) {
        float[] predicted=actor.logits(observe(g,b));
        double time=baseline(g,b)+24*predicted[0];
        double contact=Math.max(0,8*predicted[1]);
        return time + 1.5*contact;
    }
}
