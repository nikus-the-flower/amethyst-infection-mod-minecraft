package com.amethystmod.client.cutscene;

import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static java.lang.Math.*;

/**
 * The ending's effects around the real temple, in the stage's frame (the impact site on the platform, local +Z
 * towards the arena): the strike on the Heart, its core rising into the giant, the fragments of the breached wall,
 * the violet cracks running over the arena floor, the tears in space around the temple and the sparks of the
 * rite. The world itself (sky, ground, temple, crystal, players) is the game's: nothing here stands in for it.
 * The arena's centre is read from the scene's {@code arena} point every frame. Every piece is evaluated at the
 * scene tick, so seeking is exact.
 */
final class FinaleSet implements CutsceneEffect {
	private static final int SLATE=0x493760, VIOLET=0x993efa;
	private static final double DEG=PI/180, TAU=2*PI;
	private static final int[][] SIDES={{2,3,1,0},{5,7,6,4},{4,6,2,0},{3,7,5,1},{6,7,3,2},{1,5,4,0}};
	private static final double[] LIGHT={.9,.73,1.1,.54,1.34,.43};
	/** The tears in space: how many, and points along each. */
	private static final int RIFTS=11, SEGMENTS=14;
	private final Vector3f[] corners=new Vector3f[8];
	private final TimeRite light=new TimeRite();
	private Matrix4f stage;
	private VertexConsumer mesh;
	/** The arena's centre this frame, stage-local (the Heart stands there, the giant rises there). */
	private double ax, az=96;
	/** The rising core this frame (stage-local) and how bright. */
	private double coreX, coreY, coreZ;
	/** The tears this frame: edge points and openings, filled once in render and drawn by both passes. */
	private final double[][] riftA=new double[RIFTS][(SEGMENTS+1)*3], riftB=new double[RIFTS][(SEGMENTS+1)*3];
	private final double[] riftPower=new double[RIFTS];

	FinaleSet() {
		for(int i=0;i<8;i++) corners[i]=new Vector3f();
	}

	private static double smooth(double t) {
		double f=clamp(t,0,1);
		return f*f*(3-2*f);
	}

	private static double noise(int i) {
		double f=sin(i*79.312)*12343.593;
		return f-floor(f);
	}

	private static int shade(int rgb,double v) {
		return 0xff000000 | min(255,(int)((rgb>>16&255)*v))<<16
				| min(255,(int)((rgb>>8&255)*v))<<8 | min(255,(int)((rgb&255)*v));
	}

	/** The old set's Heart stood at (-4, 42): its effects move with it to the real arena's centre. */
	private double hx(double x) {
		return x+ax+4;
	}

	private double hz(double z) {
		return z+az-42;
	}

	private Matrix4f at(double x,double y,double z) {
		return new Matrix4f(stage).translate((float)x,(float)y,(float)z);
	}

	private Matrix4f spin(Matrix4f m,double x,double y,double z) {
		return m.rotateZYX((float)(z*DEG),(float)(y*DEG),(float)(x*DEG));
	}

	private void solid(Matrix4f m,double x,double y,double z,double w,double h,double d,int rgb,double tip) {
		for(int i=0;i<8;i++) {
			double s=(i&2)==0?1:tip;
			m.transformPosition((float)(x+((i&1)==0?-.5:.5)*w*s),(float)(y+((i&2)==0?-.5:.5)*h),
					(float)(z+((i&4)==0?-.5:.5)*d*s),corners[i]);
		}
		for(int i=0;i<6;i++) {
			int color=shade(rgb,LIGHT[i]);
			for(int k:SIDES[i]) {
				Vector3f p=corners[k];
				mesh.vertex(p.x,p.y,p.z).color(color);
			}
		}
	}

	private static Vec3d local(EffectFrame e,Vec3d point) {
		return point.subtract(e.pos).rotateY((float)(e.yaw*DEG));
	}

	// Fine splinters travel ahead of the rotating masonry and fan out around the flight path.
	private void splinters(double age) {
		for(int i=0;i<148;i++) {
			double t=age-2*noise(i), q=i*2.39996;
			if(t<0 || t>=24)continue;
			double r=1.3+noise(i+55)*1.5+t*(.15+.48*noise(i+31));
			double size=(.07+.15*noise(i+19))*(1-smooth((t-14)/10));
			Matrix4f m=spin(at(.4+cos(q)*r,9+sin(q)*r+.21*t-.021*t*t,64-t*(.55+1.24*noise(i+77))),i+t*13,i*7,t*21);
			solid(m,0,0,0,size,size*2.5,size*.72,i%4==0?0xd4c7ee:SLATE,.16);
		}
	}

	// The Heart's last pulse carried up into the forming giant.
	private void core(EffectFrame e,double t) {
		double u=smooth((t-73)/55),a=1-smooth((t-121)/22);
		Vec3d giant=e.scene.point("giant.core");
		double gy=15,gx=ax,gz=az;
		if(giant!=null && e.localTime>=260) {
			Vec3d l=local(e,giant);
			gx=l.x;gy=l.y;gz=l.z;
		}
		coreX=ax+(gx-ax)*u;
		coreY=6.5+(gy-6.5)*u+sin(PI*u)*5;
		coreZ=az+(gz-az)*u;
		if(a<.01)return;
		Matrix4f m=spin(at(coreX,coreY,coreZ),0,t*6,0);
		int color=((int)(255-110*u)<<16)|0x2900|(int)(71+176*u);
		for(int j=0;j<2;j++) {
			solid(m,0,1.21*a,0,2.3*a,2.42*a,2.3*a,color,.02);
			m.rotateX((float)PI);
		}
	}

	// Tears in space itself, fixed around the temple and over the horizon, not on the giant: they open one by
	// one while the giant forms and stay open until the fall. Dark inside (drawn here), bright edges (particles).
	private void rifts(double t) {
		for(int i=0;i<RIFTS;i++) {
			double start=122+noise(i+40)*118;
			double power=smooth((t-start)/30)*(1-smooth((t-588)/10));
			riftPower[i]=power;
			if(power<.01)continue;
			double q=TAU*(i+.5)/RIFTS+.31,dist=44+noise(i+3)*36;
			double cx=ax+dist*cos(q),cz=az+dist*sin(q);
			double y0=i%3==0?9+noise(i+7)*16:i%3==1?58+noise(i+8)*30:28+noise(i+9)*20;
			double tilt=(noise(i+11)-.5)*1.3,len=(18+noise(i+12)*30)*(.6+.4*power);
			// along the tear: across the line of sight from the arena, leaning; its face turned to the arena
			double dx=-sin(q),dy=tilt,dz=cos(q),n=sqrt(dx*dx+dy*dy+dz*dz);
			dx/=n;dy/=n;dz/=n;
			double rx=cos(q),rz=sin(q);
			// the opening's direction: in the tear's plane, square to its length
			double ox=dy*rz,oy=dz*rx-dx*rz,oz=-dy*rx,on=sqrt(ox*ox+oy*oy+oz*oz);
			ox/=on;oy/=on;oz/=on;
			double width=(.9+noise(i+20)*2.2)*power;
			for(int j=0;j<=SEGMENTS;j++) {
				double f=(double)j/SEGMENTS-.5,wobble=(noise(i*31+j)-.5)*3.2*sin(PI*(f+.5));
				double open=smooth((t-start-abs(f)*24)/14);
				double gap=sin(PI*(f+.5))*width*(.5+noise(i*17+j))*open;
				double px=cx+dx*len*f+ox*wobble,py=y0+dy*len*f+oy*wobble,pz=cz+dz*len*f+oz*wobble;
				riftA[i][j*3]=px+ox*gap;riftA[i][j*3+1]=py+oy*gap;riftA[i][j*3+2]=pz+oz*gap;
				riftB[i][j*3]=px-ox*gap;riftB[i][j*3+1]=py-oy*gap;riftB[i][j*3+2]=pz-oz*gap;
			}
			int alpha=(int)(225*power);
			int deep=alpha<<24|0x07020f,mid=alpha<<24|0x1a0838;
			for(int j=0;j<SEGMENTS;j++) {
				double[] a=riftA[i],b=riftB[i];
				int k=j*3,l=k+3;
				mesh.vertex(stage,(float)a[k],(float)a[k+1],(float)a[k+2]).color(mid);
				mesh.vertex(stage,(float)a[l],(float)a[l+1],(float)a[l+2]).color(mid);
				mesh.vertex(stage,(float)b[l],(float)b[l+1],(float)b[l+2]).color(deep);
				mesh.vertex(stage,(float)b[k],(float)b[k+1],(float)b[k+2]).color(deep);
			}
		}
	}

	private void riftEdges(Chronomancy fx,double t) {
		for(int i=0;i<RIFTS;i++) {
			double power=riftPower[i];
			if(power<.01)continue;
			double[] a=riftA[i],b=riftB[i];
			for(int j=0;j<SEGMENTS;j++) {
				int k=j*3,l=k+3;
				double flicker=.62+.25*sin(t*.07+i+j*.6);
				fx.beam(a[k],a[k+1],a[k+2],a[l],a[l+1],a[l+2],.5,0x7020ff,.8*power*flicker);
				fx.beam(b[k],b[k+1],b[k+2],b[l],b[l+1],b[l+2],.5,0x7020ff,.8*power*flicker);
				fx.beam(a[k],a[k+1],a[k+2],a[l],a[l+1],a[l+2],.13,0xf9aeff,.95*power);
				fx.beam(b[k],b[k+1],b[k+2],b[l],b[l+1],b[l+2],.13,0x9861ff,.95*power);
				double cx=(a[k]+b[k])*.5,cy=(a[k+1]+b[k+1])*.5,cz=(a[k+2]+b[k+2])*.5;
				double ux=(a[l]+b[l])*.5,uy=(a[l+1]+b[l+1])*.5,uz=(a[l+2]+b[l+2])*.5;
				fx.beam(cx,cy,cz,ux,uy,uz,2.6,0x4408ed,.16*power);
			}
		}
	}

	@Override
	public void render(EffectFrame e, MatrixStack matrices, VertexConsumerProvider buffers) {
		double t=FinaleClock.score(e.localTime);
		Vec3d arena=e.scene.point("arena");
		if(arena!=null) {
			Vec3d l=local(e,arena);
			ax=l.x;az=l.z;
		}
		stage=matrices.peek().getPositionMatrix();
		mesh=buffers.getBuffer(RenderLayer.getDebugQuads());
		try {
			if(e.localTime>=116 && e.localTime<142)splinters(e.localTime-116);
			if(e.localTime>=100 && e.localTime<300)core(e,72+(e.localTime-100)*.35);
			rifts(t);
		} finally {
			mesh=null;
			stage=null;
		}
		light.renderSet(e,matrices,buffers,this);
	}

	private void strike(Chronomancy fx,double t,double flash) {
		for(int i=0;i<4;i++) {
			fx.plane(hx(-4),.042,hz(42),6+3*i,t*.002*(i%2!=0?-1:1),PI/2,.67);
			fx.ring(1,.007,i%2!=0?0xa660ff:0xff9a62,1);
			for(int j=0;j<12;j++)fx.arc(0,0,.95,j*TAU/12,.23,8,.004,0xff85c4,.85);
		}
		if(t>=72) {
			double d=(t-71)*1.2;
			for(int j=0;j<3;j++) {
				fx.plane(hx(-4),6,hz(42),d*(1-.12*j),0,.38*j,1-smooth((t-88)/24));
				fx.ring(1,.025,0xe896ff,.91);
			}
			fx.flare(hx(-4),6.5,hz(40.25),5.7+1.6*smooth((t-72)/9),0xffcfef,flash*(1-smooth((t-80)/26)));
			return;
		}
		double power=smooth((t-47)/25),kick=smooth((t-2)/2)*exp(-max(0,t-4)*.17),beat=pow(sin(t*.19),10);
		for(int j=0;j<9;j++) {
			double u=smooth((t-1)/5)-j*.034;
			if(u<=0)continue;
			double x=-9+u*10,y=11.6-u*9.5;
			fx.beam(hx(x),y,hz(37.5),hx(x-1.6),y+1.25,hz(37.6),.24*(1-j/10.),0xffe6a5,1-smooth((t-6)/6));
		}
		fx.spray(hx(-4),6.7,hz(38),t-3,8,105,0xff824e);
		fx.flare(hx(-4),6.6,hz(38),1.65*kick+.36+.38*beat,0xffd079,flash);
		for(int i=0;i<155;i++) {
			double a=i*2.4,g=(noise(i)+t*.017)%1,r=(1-g)*(11+noise(i+5)*12);
			double x=cos(a),y=sin(a),z=noise(i+60)*2-1,k=r+.18+power;
			fx.beam(hx(-4+x*r),6.5+y*r,hz(42+z*r),hx(-4+x*k),6.5+y*k,hz(42+z*k),
					.022+power*.055,i%3!=0?0xff557e:0xffd498,sin(g*PI)*(.6+.4*power));
		}
	}

	// Violet light runs out through the arena floor as it splits, and motes stream up into the giant.
	private void collapse(Chronomancy fx,double t) {
		double fade=1-smooth((t-187)/23);
		for(int i=0;i<17;i++) {
			double x=ax,z=az;
			for(int j=1;j<=14;j++) {
				double a=i*2.4+.19*noise(i*300+j),r=j*2.05*smooth((t-107-i*.6-j)/7);
				double u=ax+r*cos(a),v=az+r*sin(a);
				fx.beam(x,.16,z,u,.16,v,.58,0x8516ff,fade*.8);
				fx.beam(x,.16,z,u,.16,v,.14,0xffacff,fade);
				x=u;
				z=v;
			}
		}
		for(int i=0;i<156;i++) {
			double q=2.4*i,r=5+noise(i+24)*24,f=(noise(i)+t*.013)%1;
			double x=ax+r*cos(q),z=az+r*sin(q);
			fx.beam(x,f*65,z,x,f*65+2.6,z,.11,i%4!=0?0xae52ff:0xffc7ff,fade*sin(f*PI));
		}
	}

	private void burst(Chronomancy fx,double age,double x,double y,double z,double flash) {
		if(age<0 || age>54)return;
		double alpha=1-age/54;
		fx.spray(x,y,z,age*.45,22,125,0xeb87ff);
		fx.flare(x,y,z,4*alpha,0xffdfff,alpha*flash);
		fx.plane(x,y,z,1+age*.81,0,.7,alpha);
		fx.ring(1,.012,0xc578ff,alpha);
	}

	void particles(Chronomancy fx,double film,double flash) {
		double t=FinaleClock.score(film);
		burst(fx,film-321,ax-28,34,az,flash);
		burst(fx,film-408,ax+28,34,az,flash);
		burst(fx,film-557,ax,61,az,flash);
		burst(fx,film-635,ax,63,az-5,flash);
		if(film>=100 && film<184) {
			double v=(film-100)/84;
			for(int i=0;i<68;i++) {
				double k=(noise(i)+film*.034)%1,q=i*2.4,r=1.6+noise(i+9)*3;
				double x=cos(q)*r+3*v*v,y=1+2*v+40*v*(1-v)+sin(q)*r,z=86-87.65*v+13*k-5;
				fx.beam(x,y,z,x,y+.05,z+.4+noise(i)*1.8,.013,i%4==0?0xffde99:0xb99dff,sin(PI*k)*.64);
			}
		}
		if(t<113)strike(fx,t,flash);
		if(film>=100 && film<300) {
			double age=72+(film-100)*.35;
			double u=smooth((age-73)/55),a=1-smooth((age-121)/22);
			fx.flare(coreX,coreY,coreZ,(1.55+1.5*u)*a,0xffdeff,a*smooth((t-78)/10)*flash);
			for(int i=0;i<26;i++) {
				double q=i*2.4+t*.074,r=(2+noise(i)*8)*(1-u*.83);
				double c=coreX+cos(q)*r,d=coreY+sin(q)*r;
				fx.beam(c,d,coreZ,c+sin(q)*.6,d-cos(q)*.6,coreZ-1.5,.1,i%3!=0?0xff6997:0xffe6ca,a);
			}
		}
		if(t>=163 && t<201)collapse(fx,109+(t-163)*2.65);
		riftEdges(fx,t);
		if(t<290)return;
		double now=t-290;
		for(int i=1;i<206;i++) {
			double a=i*2.39,y=(i*8.15+now*.026)%18;
			fx.spark(cos(a)*(9+i%23),y,sin(a)*(9+i%23),.038,i%2!=0?0xa669ff:0x42d5dc,.44+.29*sin(a+now*.037));
		}
	}
}
