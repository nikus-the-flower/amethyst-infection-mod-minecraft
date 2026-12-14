package com.amethystmod.client.cutscene;

import static java.lang.Math.*;

/**
 * Pure, seekable geometry in impact-local blocks. No retained particles.
 * tools/concepts/finale/magic.py also compiles this math-only subset to the WebGL preview.
 */
public final class Chronomancy {
    public interface Lines {
        void line(double x, double y, double z, double u, double v, double w, double width, int rgb, double alpha);

        // Additive layers approximate the continuous WebGL profile for line-only renderers.
        default void flare(double x,double y,double z,double dx,double dy,double width,int rgb,double alpha) {
            for(int i=1;i<=28;i++) {
                double f=i/28.0;
                double r=width*(.045+.955*(1-f)*(1-f));
                line(x-dx*f,y-dy*f,z,x+dx*f,y+dy*f,z,r,rgb,alpha*(1-f*.9)*.082);
            }
        }
    }

    private final Lines pen;
    public Chronomancy(Lines lines) { pen = lines; }

    // BEGIN score
    static final double TAU = 2*PI;
    static final int GOLD = 0xffb345, LIGHT = 0xffebb2, TEAL = 0x4afbe2, ICE = 0xcefff7;
    static final int INDIGO = 0x8454ff, LILAC = 0xdf7fff, WHITE = 0xfffaff;
    double t, flash, ex, ey, ez, hx, hy, hz;
    double yaw=0;
    double cx, cy, cz, radius, ca, sa, tilt, lift, opacity;

    double ease(double x) {
        double f=max(0,min(1,x));
        return f*f*(3-2*f);
    }

    double rand(double i) {
        double f=sin(i*73.31+38.19)*14357.323;
        return f-floor(f);
    }

    void beam(double x,double y,double z,double u,double v,double w,double r,int c,double a) {
        if (a>.008 && r>.0001) pen.line(x,y,z,u,v,w,r,c,min(1,a));
    }

    // A dial has its own moving basis. Coordinates within the dial are in radii.
    void plane(double x,double y,double z,double r,double roll,double pitch,double a) {
        cx=x;cy=y;cz=z;radius=r;ca=cos(roll)*r;sa=sin(roll)*r;
        tilt=cos(pitch);lift=sin(pitch);opacity=a;
    }

    void stroke(double x,double y,double u,double v,double width,int color,double a) {
        double h=x*sa+y*ca,k=u*sa+v*ca;
        double l=x*ca-y*sa,m=u*ca-v*sa,C=cos(yaw),S=sin(yaw);
        beam(cx+l*C-h*lift*S,cy+h*tilt,cz+l*S+h*lift*C,
            cx+m*C-k*lift*S,cy+k*tilt,cz+m*S+k*lift*C,
            width*radius,color,a*opacity);
    }

    void arc(double x,double y,double r,double start,double span,int n,double w,int color,double a) {
        double u=x+r*cos(start),v=y+r*sin(start);
        for(int i=1;i<=n;i++) {
            double q=start+span*i/n,s=x+r*cos(q),h=y+r*sin(q);
            stroke(u,v,s,h,w,color,a);u=s;v=h;
        }
    }

    void ring(double r,double w,int c,double a) {
        arc(0,0,r,0,TAU,64,w,c,a);
    }

    void spoke(double angle,double r,double end,double width,int col,double a) {
        double x=cos(angle),y=sin(angle);
        stroke(x*r,y*r,x*end,y*end,width,col,a);
    }

    void polygon(int n,int step,double r,double angle,double w,int col,double a) {
        for(int i=0;i<n;i++) {
            double q=angle+TAU*i/n,b=q+TAU*step/n;
            stroke(r*cos(q),r*sin(q),r*cos(b),r*sin(b),w,col,a);
        }
    }

    // Roman hour marks. Radial inward stems, V and X strokes.
    void numerals(double phase) {
        for(int i=1;i<=12;i++) {
            double q=PI/2-i*TAU/12+phase,x=cos(q),y=sin(q);
            int digit=i%10;
            int units=digit==4 || digit==9 ? 1 : digit%5;
            boolean v=digit>=4 && digit<=8;
            boolean cross=i>=9;
            int count=units+(v||cross?1:0);
            for(int j=0;j<count;j++) {
                double d=(j-(count-1)*.5)*.05;
                double u=.74*x+d*y,h=.74*y-d*x;
                boolean main=j==(digit==4 || digit==9 ? 1:0) && (v||cross);
                double l=main?.027:0,k=cross?l:0;
                stroke(u-y*l,h+x*l,u-.082*x+k*y,h-.082*y-k*x,.009,LIGHT,.94);
                if(main)stroke(u+y*l,h-x*l,u-.082*x-k*y,h-.082*y+k*x,.009,LIGHT,.94);
            }
        }
    }

    void emblem(int kind) {
        if(kind==0) {
            // Five points of the imperial crown.
            stroke(-.44,-.21,.44,-.21,.045,LIGHT,1);
            stroke(-.39,-.32,.39,-.32,.028,GOLD,1);
            for(int s=-1;s<=1;s+=2) {
                stroke(s*.44,-.21,s*.56,.27,.039,GOLD,1);
                stroke(s*.56,.27,s*.29,.04,.039,LIGHT,1);
                stroke(s*.29,.04,s*.24,.34,.029,GOLD,1);
                stroke(s*.24,.34,s*.14,.16,.03,LIGHT,1);
                stroke(s*.14,.16,0,.49,.038,GOLD,1);
            }
            polygon(4,1,.095,0,.03,TEAL,1);
        } else if(kind==1) {
            ring(.29,.034,LIGHT,1);ring(.22,.017,GOLD,.95);
            for(int i=0;i<16;i++)spoke(TAU*i/16,.36,i%2==0?.58:.46,.03,GOLD,1);
        } else if(kind==2) {
            arc(0,0,.5,PI*.32,PI*1.36,44,.04,ICE,1);
            arc(.26,0,.422,PI*.5,PI,32,.034,TEAL,1);
            arc(.29,.04,.115,0,TAU,4,.023,LIGHT,1);
        } else if(kind==3) {
            for(int s=-1;s<=1;s+=2) {
                stroke(-.35,s*.48,.35,s*.48,.04,LIGHT,1);
                stroke(-.29,s*.41,.29,-s*.41,.033,GOLD,1);
            }
            for(int i=0;i<5;i++)stroke(-.22+.04*i,-.37+.05*i,.22-.04*i,-.37+.05*i,.02,TEAL,1);
        } else {
            polygon(6,2,.52,PI/2,.017,TEAL,.9);
            polygon(4,1,.26,0,.029,LIGHT,1);
            spoke(PI/2,-.55,.55,.013,LIGHT,.9);
        }
    }

    void seal(int kind,double x,double y,double z,double r,double angle,double pitch,double a) {
        if(a<.01)return;
        plane(x,y,z,r,angle,pitch,a);
        ring(1,.018,GOLD,.92);ring(.95,.008,LIGHT,1);ring(.72,.011,TEAL,.9);
        for(int i=0;i<32;i++)spoke(TAU*i/32,.77,i%4==0?.94:.85,.014,LIGHT,.85);
        for(int i=0;i<4;i++)arc(0,0,1.08,i*PI/2+.1,1.05,13,.015,TEAL,.72);
        plane(x,y,z,r,.07*sin(.06*t+kind),pitch,a);
        emblem(kind);
    }

    void flare(double x,double y,double z,double r,int col,double a) {
        if(r<.001 || a<.008)return;
        // White centre, coloured corona and fine diffraction spikes.
        pen.flare(x,y,z,1.52*r,0,.19*r,col,a);
        pen.flare(x,y,z,0,1.96*r,.21*r,col,a);
        pen.flare(x,y,z,.58*r,0,.52*r,col,.32*a);
        pen.flare(x,y,z,0,.58*r,.52*r,col,.32*a);
        for(int s=-1;s<=1;s+=2)
            pen.flare(x,y,z,.48*r,s*.48*r,.06*r,WHITE,.48*a);
    }

    void spark(double x,double y,double z,double r,int col,double a) {
        beam(x-r,y,z,x+r,y,z,r*.20,col,a);
        beam(x,y-r*1.45,z,x,y+r*1.45,z,r*.23,col,a);
    }

    void spray(double x,double y,double z,double age,double size,int count,int color) {
        if(age<0 || age>22)return;
        for(int i=0;i<count;i++) {
            double q=TAU*rand(i+8),r=size*(.35+.85*rand(i+92)),d=age/20;
            double vx=cos(q)*r,vy=sin(q)*r,vz=(rand(i+13)-.5)*r;
            double a=1-ease(d),h=1-exp(-d*2),l=h-.1*a;
            beam(x+vx*h,y+vy*h-d*d*size*.48,z+vz*h,x+vx*l,y+vy*l-d*d*size*.48,z+vz*l,
                size*.009*(1-d*.65),i%3==0?WHITE:color,a);
        }
    }


    double shell(double x,double y) {
        double flex=ease((t-19)/6)*(1-ease((t-145)/14))*(.24+.07*sin(t*.45));
        return 3.64-flex*exp(-.51*((x+.6)*(x+.6)+(y-2.6)*(y-2.6)))-.065*((x+.6)*(x+.6)+(y-2)*(y-2));
    }

    void shield() {
        double open=ease(t/8),fade=1-ease((t-154)/15),r=3.35*open;
        if(open*fade<.01)return;
        // Project a honeycomb onto a shallow convex surface. The centre remains transparent.
        for(int i=-5;i<=5;i++)for(int j=-5;j<=5;j++) {
            double x=i*.69,y=(j+.5*abs(i%2))*.7967;
            double d=sqrt(x*x+y*y);
            if(d>r-.24)continue;
            double a=fade*(.085+.15*d/r+.12*pow(.5+.5*cos(d*6-t*.32),5));
            for(int k=0;k<3;k++) {
                double q=k*PI/3;
                double u=x-.6+.46*cos(q),v=y+2+.46*sin(q);
                double l=x-.6+.46*cos(q+PI/3),h=y+2+.46*sin(q+PI/3);
                beam(u,v,shell(u,v),l,h,shell(l,h),.009,TEAL,a);
            }
        }
        for(int i=0;i<56;i++){
            double q=TAU*i/56,d=r*(.97+.04*sin(t*.17+i)),x=-.6+d*cos(q),y=2+d*sin(q);
            spark(x,y,shell(x,y),.022+.027*rand(i),i%4==0?GOLD:TEAL,fade);
        }
        plane(-.6,2,shell(-.6+r,2),r,.003*t,0,fade);
        ring(1,.009,TEAL,.98);ring(.973,.003,LIGHT,.86);
        ring(.87,.003,TEAL,.55);
        for(int i=0;i<96;i++)spoke(TAU*i/96,.899,i%8==0?.97:.925,.004,GOLD,.88);
        polygon(12,2,.976,0,.002,ICE,.38);
        // Fractures persist, then separate as the barrier breaks.
        for(int i=0;i<6;i++) {
            double age=t-20-22*i;
            if(age<0)continue;
            double x=-.6+.38*cos(i*2.4),y=2.6+.38*sin(i*2.4);
            for(int j=0;j<3;j++) {
                double u=x,v=y,q=2.094*j+i*1.72;
                for(int k=0;k<7;k++) {
                    double step=ease((age-k*.95)/2);
                    if(step==0)break;
                    double angle=q+1.6*(rand(i*70+j*8+k)-.5);
                    double len=(.22+.22*rand(k+i*4))*(.8+.1*i)*step;
                    double l=u+len*cos(angle),h=v+len*sin(angle);
                    if((l+.6)*(l+.6)+(h-2)*(h-2)>10.8)break;
                    double z=shell(u,v),w=shell(l,h);
                    beam(u,v,z,l,h,w,.034-.003*k,k<2?ICE:TEAL,fade*(.55+.45*exp(-age*.1)));
                    if(k==3)beam(l,h,w,l+.13*sin(angle),h-.13*cos(angle),w,.007,LIGHT,fade*.7);
                    u=l;v=h;
                }
            }
        }
        if(t>146)spray(-.6,2,3,t-146,4,92,TEAL);
    }

    // Fixed in the impact frame, independent of the giant's pose. Some tears
    // climb from the horizon, others cross the dome high above the arena.
    void faults() {
        for(int i=0;i<19;i++) {
            double q=TAU*(i+.33)/19,dx=cos(q),dz=sin(q);
            double distance=68+29*rand(i+9),seed=i*73;
            double x0=distance*dx,z0=31+distance*dz;
            double start=i%3==0?-12:rand(i+81)*67;
            double power=ease((t-start)/22)*(1-ease((t-231)/18));
            if(power<.01)continue;
            boolean sky=i%3==1;
            double y0=sky?56+rand(i+40)*34:i%3==0?-.3:9+rand(i+34)*29;
            double rise=sky?15*(rand(i)-.5):32+rand(i+11)*57;
            double run=(i%2==0?1:-1)*(sky?66+40*rand(i+14):14+rand(i+56)*34);
            double width=(.42+rand(i+20)*1.58)*power;
            double lastX=x0,lastY=y0,lastZ=z0,old=0;
            for(int j=1;j<=16;j++) {
                double f=j/16.0,noise=rand(seed+j)-.5;
                double spread=sin(PI*f),drift=run*f+(sky?3:12)*noise+5*sin(f*8)*spread;
                double x=x0-dz*drift-dx*spread*(sky?47:9);
                double z=z0+dx*drift-dz*spread*(sky?47:9);
                double y=y0+rise*f+(sky?15:3)*noise;
                double open=ease((t-start-j*1.1)/9);
                double gap=spread*width*(.56+rand(seed+20+j)*1.62)*(i%4==0?2.45:1.26)*open;
                double a=power*open*(.62+.23*sin(t*.066+i+f*5))*(1-.5*pow(f,6));
                double nx=sky?0:-dz,ny=sky?1:0,nz=sky?0:dx;
                beam(lastX,lastY,lastZ,x,y,z,width*3.1,0x4408ed,a*.19);
                // Suspended facets inside the widest openings.
                if(gap>1.3) {
                    double d=.39*gap*sin(t*.022+seed+j);
                    double p=x+nx*d,r=y+ny*d,o=z+nz*d;
                    double k=.27*gap;
                    beam(p,r+k,o,p+nx*k+dz*k,r+ny*k,o+nz*k-dx*k,.12,0xdcabff,.83*a);
                    beam(p+nx*k+dz*k,r+ny*k,o+nz*k-dx*k,p,r-k,o,.084,0x953fff,a);
                    beam(p,r-k,o,p,r+k,o,.12,INDIGO,.84*a);
                }
                for(int s=-1;s<=1;s+=2) {
                    double l=lastX+nx*old*s,h=lastY+ny*old*s,k=lastZ+nz*old*s;
                    double u=x+nx*gap*s,v=y+ny*gap*s,w=z+nz*gap*s;
                    beam(l,h,k,u,v,w,.46*width,0x7020ff,.81*a);
                    beam(l,h,k,u,v,w,.12*width,s<0?0xf9aeff:0x9861ff,.92*a);
                    if(j%4==2 && (j%8==2?1:-1)==s) {
                        double reach=(5+rand(seed+j+39)*12)*open;
                        for(int m=0;m<4;m++) {
                            double b=reach*(.27+.25*sin(seed+j+m*2.7))*s;
                            double p=u+nx*b-dz*run*.049,r=v+ny*b+rise*.049,o=w+nz*b+dx*run*.049;
                            beam(u,v,w,p,r,o,(.32-.068*m)*width,LILAC,a);
                            u=p;v=r;w=o;
                        }
                    }
                }
                lastX=x;lastY=y;lastZ=z;old=gap;
            }
        }
    }

    // The outer sheath ends on a circle on the curved ward, so the impact
    // keeps its diameter even when viewed straight down the shaft.
    void footprint(double a) {
        double g=ease((t-19)/6),d=g*(2.92+.09*sin(t*.41));
        for(int i=0;i<48;i++) {
            double q=TAU*i/48,dx=cos(q),dy=sin(q);
            double x=-.6+d*dx,y=2+d*dy,z=shell(x,y);
            double b=a*g*(.63+.29*sin(5*q+t*.24));
            double u=ex+dx*2.1,v=ey+dy*1.6,w=ez-dy*1.6;
            beam(x,y,z,u,v,w,.41,0x4e08ff,.11*b);
            if(i%4==0)beam(x,y,z,u,v,w,.078,0x9844ff,.54*b);
            double l=-.6+d*cos(q+TAU/48),h=2+d*sin(q+TAU/48);
            beam(x,y,z,l,h,shell(l,h),.33,0x902aff,.46*b);
            double inner=.58*d;
            beam(-.6+inner*dx,2+inner*dy,shell(-.6+inner,2),x,y,z,.42,0x6918ff,.24*b);
            beam(x,y,z,l,h,shell(l,h),.064,LILAC,b);
            double f=(rand(i)+t*.048)%1;
            beam(x,y,z,x+dx*f*.98,y+dy*f*.98,z+f*.42,.034,LILAC,b*(1-f));
        }
    }

    // One uninterrupted shaft. The outer filaments and wavefronts travel along it.
    void torrent(double x,double y,double z,double size,double a) {
        if(a<.01)return;
        double dx=ex-x,dy=ey-y,dz=ez-z;
        double r=size*(1+.065*sin(t*.49)+.04*sin(t*.96));
        beam(x,y,z,ex,ey,ez,3.7*r,0x5507ff,.105*a);
        beam(x,y,z,ex,ey,ez,1.86*r,0x6500ff,.42*a);
        beam(x,y,z,ex,ey,ez,1.12*r,0x941bff,.47*a);
        beam(x,y,z,ex,ey,ez,.38*r,0xffeeff,.77*a);
        double h=sqrt(dy*dy+dz*dz),C=dz/max(.01,h),S=dy/max(.01,h);
        for(int j=0;j<4;j++) {
            double u=x,v=y,w=z;
            for(int i=1;i<=70;i++) {
                double f=i/70.0,q=j*PI*.5+f*(j%2==0?21:-26)+t*(j%2==0?.24:-.31);
                double b=r*(.72+f*.17+.12*sin(q*3+t*.4)+.16*rand(i+j*71))*ease(f*24)*ease((1-f)*20);
                double l=x+dx*f+b*cos(q),m=y+dy*f+C*b*sin(q),n=z+dz*f-S*b*sin(q);
                beam(u,v,w,l,m,n,.05*r,j%2==0?0xbf60ff:INDIGO,.65*a);
                u=l;v=m;w=n;
            }
        }
        for(int i=0;i<6;i++) {
            double f=1-(i/6.0+t*.018)%1;
            plane(x+dx*f,y+dy*f,z+dz*f,(1.13+.25*f)*r,t*.07+i,-.71,a*sin(PI*f));
            for(int j=0;j<3;j++)arc(0,0,1,j*TAU/3,1.48,16,.034,LILAC,.83);
        }
        flare(ex,ey,ez,2.3*r,WHITE,a*.56);
    }

    void pressure() {
        double x=-.6,y=2.14,z=shell(x,y),g=ease((t-12)/8),a=1-ease((t-146)/11);
        flare(ex,ey,ez,6*ease(t/13),LILAC,a*.65);
        torrent(ex+(x-ex)*g,ey+(y-ey)*g,ez+(z-ez)*g,(2.78+.54*ease((t-20)/98))*g,a*g);
        if(t<20)return;
        footprint(a);
        spark(x,y,z,.67+.1*sin(t*.6),ICE,.75*a);
        for(int i=0;i<3;i++) {
            double f=((t-20)/32+i/3.0)%1;
            double d=.19+2.55*f;
            plane(x,y,shell(x+d,y),d,-t*.04,0,(1-f)*a);
            ring(1,.023,ICE,1);ring(.93,.01,GOLD,.85);
        }
        for(int i=0;i<120;i++) {
            double f=((t-20)*.048+rand(i))%1,q=i*2.4;
            double d=f*(2+3*rand(i+8)),u=x+d*cos(q),v=y+d*sin(q)-1.4*f*f,w=z+f*rand(i+4)*3;
            beam(u,v,w,u+.23*cos(q),v+.23*sin(q)-.07*f,w+.09,.035,i%3==0?GOLD:ICE,a*(1-f));
        }
        // Reflections erupt only when pressure peaks. They remain rooted in the shield.
        for(int i=0;i<6;i++) {
            double age=t-20-22*i;
            if(age<0 || age>23)continue;
            spray(x,y,z,age,4.2,54,LILAC);
            for(int j=0;j<(i%2==0?2:3);j++) {
                double b=age-2*j,f=ease(b/5),s=ease(b/2)*(1-ease((b-8)/9));
                double side=(j+i)%2==0?-1:1;
                double u=x+side*(21+rand(i+7*j)*24)*f,v=y+(j==2?32:3+rand(i*4+j)*16)*f,w=z+(9+rand(5*i+2*j)*29)*f;
                beam(x,y,z,u,v,w,2.4*s,0x6300ff,.39*s);
                beam(x,y,z,u,v,w,.91*s,0x751dff,.76*s);
                beam(x,y,z,u,v,w,.26*s,0xca88ff,.89*s);
                if(b>=5)spray(u,v,w,b-5,6,26,LILAC);
            }
        }
    }

    void clock(double x,double y,double z,double r,double spin,double pitch,double a) {
        if(a<.01)return;
        plane(x,y,z,r,spin,pitch,a);
        ring(1,.007,GOLD,1);ring(.978,.002,LIGHT,1);
        ring(.82,.003,TEAL,1);ring(.632,.004,GOLD,.95);
        ring(.596,.002,LIGHT,.8);
        for(int i=0;i<120;i++)spoke(i*TAU/120,i%10==0?.834:.905,.961,i%10==0?.009:.003,LIGHT,.92);
        numerals(0);
        plane(x,y,z,r,-spin*1.7,pitch,a);
        polygon(12,4,.593,0,.003,TEAL,.66);
        polygon(6,1,.54,0,.004,LIGHT,.85);
        for(int i=0;i<6;i++)arc(.54*cos(i*PI/3),.54*sin(i*PI/3),.028,0,TAU,4,.008,ICE,1);
        for(int i=0;i<6;i++)arc(0,0,1.043,i*PI/3,.69,15,.006,TEAL,.92);
        spoke(-t*.042,.36,.91,.006,GOLD,1);
        spoke(t*.013,.36,.68,.009,LIGHT,1);
    }


    void rite() {
        double fly=ease((t-106)/44),burst=ease((t-174)/19),vanish=1-ease((t-176)/18);
        double x=-.9,y=1.37+fly*2.5;
        double a=ease((t-87)/17)*vanish;
        if(a<=0)return;
        // The hand draws the first seal. Its five satellites correspond to the old Empire.
        seal(4,hx,hy,hz-.09,.37*a*(1+5*burst),t*.064,.28,a);
        double r=2.15*(.22+.78*ease((t-96)/33))*(1+3.1*burst);
        clock(x,y,5.55,r*1.25,-t*.008,0,a);
        // Counter-rotating horizontal and inclined orbits, underfoot and overhead.
        for(int j=-1;j<=1;j+=2) {
            double spread=ease((t-102)/30);
            plane(x,y+j*1.49*spread,3.55,r*(j<0?1.69:1.04),j*t*.025,PI/2+j*.13,a*spread);
            ring(1,.009,GOLD,1);ring(.93,.004,TEAL,1);
            polygon(12,3,.92,0,.003,ICE,.69);
            for(int k=0;k<60;k++)spoke(k*TAU/60,.94,k%5==0?1.05:.99,.006,LIGHT,1);
        }
        for(int i=0;i<5;i++) {
            double b=ease((t-98-i*5)/17)*vanish;
            if(b<=0)continue;
            double q=PI*.5+i*TAU/5+.12*sin((t-122)*.041);
            double u=x+1.58*r*cos(q),v=y+1.58*r*sin(q),w=3.46+1.29*sin(2*q+t*.028)-burst*2;
            if(i==0){u=x;v=y+1.69*r;}
            beam(x+.97*r*cos(q),y+.97*r*sin(q),5.55,u,v,w,.012,GOLD,.7*b);
            yaw=.68*cos(q)+.21*sin(t*.038+i);
            seal(i,u,v,w,(i==0?.46:.37)*r*b,t*(i%2==0?.024:-.024),-.49*sin(q),b);
            yaw=0;
            spark(u+.27*r*b*cos(q+t*.06),v+.27*r*b*sin(q+t*.06),w,.08,LIGHT,b);
        }
        // Streams spiral upward behind Ricardo, tightening as his palms meet.
        for(int i=0;i<99;i++) {
            double f=(rand(i)+t*.013)%1,q=i*2.4+f*3+t*.03;
            double d=(.56+rand(i+8))*(1+.8*fly)*(1-.55*f);
            double u=x+d*cos(q),v=.05+f*(y+.95),w=3.55+d*sin(q);
            beam(u,v,w,u-.032*sin(q),v+.09*rand(i+2),w+.032*cos(q),.015,i%3==0?TEAL:GOLD,a*sin(f*PI));
        }
        double merge=ease((t-158)/13);
        if(merge>0){
            spark(hx,hy,hz,(.12+merge*.24)*a,LIGHT,flash);
            for(int i=0;i<5;i++) {
                double q=i*TAU/5+t*.037;
                beam(x+cos(q)*r*.56,y+sin(q)*r*.56,5.55,hx,hy,hz,.011,TEAL,merge*a);
            }
        }
        if(t>174)spray(hx,hy,hz,t-174,5,120,GOLD);
    }

    void rift() {
        double a=ease((t-115)/24),r=(.08+1.87*ease((t-123)/56));
        if(a<=0)return;
        // Rings rise past the eyes so the view can fall without clipping terrain.
        double fall=ease((t-201)/26);
        for(int i=0;i<4;i++) {
            double h=fall*4.8-i*.66;
            if(h<=0)continue;
            plane(0,h,0,r*.8,-t*.04+i,PI/2,ease(h/.45)*.78);
            ring(1,.011,i%2==0?TEAL:GOLD,1);
            for(int j=0;j<36;j++)spoke(j*TAU/36,.9,1,.007,ICE,.75);
        }
        clock(0,.045,0,r,t*.016,PI/2,a);
        plane(0,.085,0,r,-t*.02,PI/2,a);
        for(int i=0;i<5;i++){
            arc(0,0,.33+.045*i,t*.04+i*TAU/5,PI*.93,32,.012,i%2==0?TEAL:INDIGO,.84);
        }
        for(int i=0;i<12;i++){
            double q=TAU*i/12+t*.041;
            for(int j=0;j<6;j++){
                double v=q+j*.25,d=r*(.08+j*.047);
                beam(d*cos(v),.072,d*sin(v),(d+.047*r)*cos(v+.25),.072,(d+.047*r)*sin(v+.25),
                    .014,i%3==0?TEAL:INDIGO,a*(.34+.1*j));
            }
        }
        for(int i=0;i<64;i++) {
            double q=i*2.4+t*.024,d=r*(.84+.3*rand(i+1));
            double f=(rand(i)+t*.021)%1,x=d*cos(q),z=d*sin(q);
            beam(x,f*1.6,z,x,f*1.6+.1,z,.014,i%3==0?ICE:TEAL,a*sin(f*PI));
        }
    }

    void clash() {
        double g=ease((t-149)/26),fade=1-ease((t-177)/16);
        if(g<=0)return;
        double x=-.45,y=6.6,z=5.8;
        double dx=ex+(x-ex)*g,dy=ey+(y-ey)*g,dz=ez+(z-ez)*g;
        torrent(dx,dy,dz,3.71*g,fade*g*(1-ease((t-175)/5)));
        double b=ease((t-166)/9);
        if(b>0){
            beam(hx,hy,hz,hx+(x-hx)*b,hy+(y-hy)*b,hz+(z-hz)*b,.64,GOLD,fade);
            beam(hx,hy,hz,hx+(x-hx)*b,hy+(y-hy)*b,hz+(z-hz)*b,.27,ICE,fade);
        }
        double f=t-175;
        if(f>=0){
            double r=.1+f*.79;
            flare(x,y,z,(2.2+2.7*ease(f/4))*fade,0xffe6ff,flash*fade);
            for(int i=0;i<3;i++) {
                plane(x,y,z,r*(1-i*.17),i*1.07,.2+i*.45,fade);
                ring(1,.018,i==0?GOLD:i==1?TEAL:LILAC,1);
            }
            spray(x,y,z,f,12,80,GOLD);
            spray(x,y,z,f*1.25,8,54,LILAC);
        }
    }

    void draw(double tick,double intensity,double eyeX,double eyeY,double eyeZ,double handX,double handY,double handZ) {
        t=tick;flash=intensity;ex=eyeX;ey=eyeY;ez=eyeZ;hx=handX;hy=handY;hz=handZ;
        // Slow the cast while the viewer looks down, keeping the rift in real time.
        t=tick-40*ease((tick-182)/86);
        faults();
        if(t<169)shield();
        if(t<157)pressure();
        t-=60;
        if(t<194)rite();
        if(t<193)clash();
        t=tick-60;
        rift();
    }
    // Projected in units of viewport height. Zero is the camera handoff.
    double aperture(double age) {
        double f=1-ease((age+30)/29);
        return f*(.43+.58*f);
    }

    void passage(double age) {
        t=age;
        double a=ease((age+30)/10)*(1-ease((age-1)/17));
        if(a<=0)return;
        double r=aperture(age),spin=age*.034;
        if(r>.001) {
            plane(0,0,0,r,spin,0,a);
            ring(1,.018,INDIGO,.84);
            ring(1.015,.005,ICE,.94);
            ring(1.105,.005,GOLD,.9);
            for(int i=0;i<60;i++)spoke(TAU*i/60,1.04,i%5==0?1.15:1.079,.007,LIGHT,.88);
        }
        // The same rings and falling sparks run through both sides of the cut.
        for(int i=0;i<6;i++) {
            double f=(age+41)/33+i/6.0;
            f-=floor(f);
            double d=.025+f*f*1.23;
            if(d<r)continue;
            double b=ease((d-r)/.09)*(1-ease((d-.7)/.5))*a;
            plane(0,0,0,d,spin+i,0,b);
            ring(1,.007,i%2==0?TEAL:INDIGO,.75);
            for(int j=0;j<6;j++)arc(0,0,.94,j*TAU/6,.74,11,.006,i%2==0?GOLD:LILAC,.83);
            for(int j=0;j<30;j++)spoke(j*TAU/30,.96,1,.006,ICE,.7);
        }
        for(int i=0;i<153;i++) {
            double q=i*2.4+spin*.34,f=(age+40)*.037+rand(i);
            f-=floor(f);
            double d=.017+f*f*1.28,l=d+.006+.12*f*f;
            double b=a*ease((d-r)/.08)*(1-ease((d-.8)/.45));
            beam(d*cos(q),d*sin(q),0,l*cos(q),l*sin(q),0,.001+.0015*f,i%3==0?GOLD:i%3==1?TEAL:LILAC,b);
        }
        double star=exp(-age*age/28);
        // The last glint of the portal becomes the vanishing point.
        if(star>.005) {
            for(int i=0;i<8;i++) {
                double q=TAU*i/8+spin,d=(i%2==0?.069:.032)*star;
                for(int j=0;j<12;j++) {
                    double f=j/12.0,l=(j+1)/12.0;
                    beam(f*d*cos(q),f*d*sin(q),0,l*d*cos(q),l*d*sin(q),0,
                        .013*(1-f)*(1-f),i%2==0?LIGHT:ICE,a*star*(1-f));
                }
            }
        }
    }

    // The camera is above the set for this cut. The rings move towards it.
    public void tunnel(double age) {
        t=age;
        double spin=age*.012;
        for(int i=0;i<14;i++) {
            double z=98*((100+i*7-age*.92)/98-floor((100+i*7-age*.92)/98));
            double q=z*.048+spin;
            double x=sin(q)*z*.053,y=cos(q*1.3)*z*.038;
            double a=(1-ease((z-42)/55))*ease(z/3);
            if(i%4==0)clock(x,y,z,4.7,q,0,a);
            else {
                plane(x,y,z,4.6+.3*sin(q),q,0,a);
                ring(1,.014,i%3==0?TEAL:INDIGO,.84);
                for(int k=0;k<24;k++)spoke(TAU*k/24,.93,1.04,.012,GOLD,.64);
                for(int k=0;k<3;k++)arc(0,0,.92,k*TAU/3,1.35,21,.012,LILAC,.83);
            }
        }
        for(int i=0;i<265;i++){
            double z=(160+rand(i)*72-age*(1.15+.51*rand(i+61)))/72;
            z=72*(z-floor(z));
            double q=i*2.39+spin,r=1.6+rand(i+9)*3;
            double x=r*cos(q),y=r*sin(q),d=.23+2.6*rand(2*i+6);
            beam(x,y,z,x+.06*y,y-.06*x,z+d,.012+.016*rand(i+44),i%4==0?GOLD:i%3==0?TEAL:INDIGO,ease(z/3)*.84);
        }
        double r=2+.35*sin(spin*2);
        plane(0,0,45,r,-spin,0,1);
        polygon(8,3,1,0,.014,LIGHT,.88);
        ring(.67,.018,ICE,.9);
        spark(0,0,44,r*.75,WHITE,1);
    }
    // END score
}

