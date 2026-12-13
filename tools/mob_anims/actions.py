"""Cyclic preview choreography. Minecraft joint space, 40 samples per second."""
from collections import defaultdict
import numpy as np
from numpy import pi, sin, cos
from scipy.spatial.transform import Rotation
SIDES = (("l", 1), ("r", -1))

CLIPS = [
    [("idle","Настороженность",4),("move","Бег",2),("bite","Укус",1.6),("leap","Прыжок",2.4)],
    [("idle","Наблюдение",4),("move","Бег",2),("bite","Укус",1.8),("threat","Угроза",3)],
    [("idle","Дозор",5),("move","Шаг",3),("strike","Удар",2),("cast","Веер осколков",2.6)],
    [("idle","Выслеживание",4),("move","Бег",1.8),("slash","Взмах когтей",1.6),("leap","Прыжок",2)],
    [("idle","Пробуждение",5),("move","Тяжёлый шаг",4),("strike","Удар кулаком",2.6),("slam","Сотрясение",3.4)],
    [("idle","Парение",5),("move","Полёт",3.2),("bank","Вираж",4),("cast","Залп осколков",3)],
]


def smooth(t):
    x=np.clip(t,0,1)
    return x*x*(3-2*x)


def pulse(t,a,b,c,d):
    return smooth((t-a)/(b-a))*(1-smooth((t-c)/(d-c)))


def gait(q,k,root,t,walk,drop,flight,old):
    # Solve the two-link chain to keep each paw level on the stance half
    # of the stride. Lift the returning foot and bend the knee on compression.
    for side,s in SIDES:
        for i in range(2 if k==0 else 1):
            leg="leg_"+("fb"[i] if k==0 else "")+side
            ph=t*2*pi*(3 if k in (0,3) else 2)+(s<0)*pi+i*pi
            swing=walk*sin(ph)
            lift=walk*np.maximum(0,cos(ph))**2
            q[leg][:,0]-=q[root][:,0]
            if old:
                q[leg][:,0]-=.65*swing+.45*flight*(1-2*i)
                continue
            a,b,z,span,step={0:(6.5,5,11,4,3),2:(13,11,24,7,4.5),
                            3:(8,9,13,7.2,5),4:(14,13,27,6,3)}[k]
            z=z-drop-step*lift-flight*2
            # The hips follow the pitched spine. Compensate at the ankles.
            hip_z=(-7 if i==0 else 7) if k==0 else 3 if k==3 else 0
            z+=hip_z*sin(q[root][:,0])
            f=-span*swing+flight*(-4 if i==0 else 5)
            bend=(1 if k==0 and i==0 else -1)*np.arccos(
                np.clip((z*z+f*f-a*a-b*b)/(2*a*b),-1,1))
            thigh=np.arctan2(f,z)+np.arctan2(b*sin(bend),a+b*cos(bend))
            rest=np.radians(13 if k==0 and i==0 else -25 if k==0 else -38 if k==3 else 0)
            q[leg][:,0]+=thigh-rest
            q[leg+"_low"][:,0]+=-bend+2*rest+(np.radians(3) if k==3 else 0)
            q[leg+"_foot"][:,0]+=bend-thigh+(-rest if k!=3 else np.radians(35))
            q[leg+"_foot"][:,0]+=.32*lift+.23*flight


def pose(k,action,t,old):
    q=defaultdict(lambda:np.zeros((len(t),6)))
    walk=float(action=="move")
    root=("body","thorax","torso","torso","torso","body")[k]
    a=t*2*pi
    beat=sin(2*a)
    wind=pulse(t,.06,.33,.36,.48)
    hit=pulse(t,.36,.49,.54,.79)
    recover=pulse(t,.51,.63,.66,.94)
    drop=0*t
    flight=0*t
    q["head"][:,1]+=(.30 if action=="idle" else .07)*sin(a)
    q["head"][:,0]+=.047*beat
    if k in (0,3):
        wolf=k==0
        q[root][:,0]+=.034*beat+.05*walk*sin(a*6)
        drop+=.32*(1-cos(a*2))+walk*(1.15+.46*sin(6*a))
        q["tail"][:,1]+=.31*sin(a)+walk*.22*sin(3*a)
        q["tail_b"][:,1]+=.35*sin(a-.95)+walk*.24*sin(3*a-.7)
        q["tail"][:,0]+=.11*sin(2*a-.4)
        q["tail_b"][:,0]+=.12*sin(2*a-1)
        if action=="idle":
            q["head"][:,2]+=.15*pulse(t,.21,.33,.45,.65)
            q["jaw"][:,0]+=.10+.045*beat
        if action=="leap":
            u=np.clip((t-.3)/.43,0,1)
            flight=4*u*(1-u)
            crouch=pulse(t,.04,.22,.25,.32)+.86*pulse(t,.68,.74,.77,.94)
            drop+=(3 if wolf else 4)*crouch
            q[root][:,0]+=.15*crouch-.39*sin(2*pi*u)
            q[root][:,4]-=flight*(10 if wolf else 14)
            q[root][:,5]+=4*pulse(t,.04,.2,.26,.4)-8*smooth(u)+8*smooth((t-.75)/.25)
            q["tail"][:,0]+=.29*flight
            q["jaw"][:,0]+=.61*pulse(t,.21,.38,.56,.67)
            q["head"][:,0]-=.48*q[root][:,0]
        if action in ("bite","slash"):
            q[root][:,5]+=3*wind-5.8*hit
            q[root][:,0]+=-.15*wind+.22*hit
            q["head"][:,0]+=-.37*wind+.21*hit
            q["jaw"][:,0]+=.73*pulse(t,.12,.32,.43,.53)
            drop+=1.2*hit
        for side,s in SIDES:
            q["ear_"+side][:,0]+=-.26*pulse(t,.17,.22,.24,.31)-.60*flight
            q["arm_"+side][:,0]+=.38*s*walk*sin(3*a)-flight
            if not wolf and action=="leap":
                q["arm_"+side][:,0]-=.73*crouch
            if action=="slash":
                q["arm_"+side][:,0]-=1.6*wind+1.23*hit+.33*recover
                q["arm_"+side][:,2]-=s*.76*wind
                q["arm_"+side+"_low"][:,0]+=1.05*hit
                q["talon_"+side][:,0]-=.65*hit
        q["neck"][:,0]+=.11*beat-.24*flight
    elif k==1:
        threat=pulse(t,.1,.36,.64,.92) if action=="threat" else 0
        q["abdomen"][:,0]+=.095*beat+.25*threat
        q[root][:,4]+=.38*beat-.95*threat
        q[root][:,0]-=.32*threat
        if action=="bite":
            q["head"][:,0]+=.12*hit-.22*wind
            q[root][:,5]+=2*wind-4*hit
            q[root][:,0]+=.05*hit-.13*wind
        for side,s in SIDES:
            q["jaw_"+side][:,2]+=s*(.12*beat-.37*threat+(.34*hit-.5*wind if action=="bite" else 0))
            for i in range(4):
                leg=f"leg_{side}{i}"
                phase=3*a+i*pi+(s<0)*pi+.27*i
                step=walk*np.maximum(0,sin(phase))**2
                raise_front=threat if i==0 else 0
                q[leg][:,1]+=.29*s*walk*cos(phase)
                q[leg if old else leg+"_arch"][:,2]-=s*(.38*step+.04*beat+.96*raise_front)
                if old:
                    q[leg+"_b"][:,2]+=s*(.34*step+.04*beat-.29*raise_front)
                    continue
                # Resolve the lower link against the floor plane even as the
                # thorax leans forward. The front pair lifts in the threat pose.
                pitch=q[root][:,0]
                yaw=np.radians((62,24,-16,-53)[i])+s*q[leg][:,1]
                upper=np.radians(-32)+s*q[leg+"_arch"][:,2]
                z=(-3.6,-1.2,1.2,3.6)[i]
                a1=cos(pitch)
                a2=sin(pitch)*sin(yaw)
                knee=10*(a1*sin(upper)+a2*cos(upper))
                height=8-q[root][:,4]+z*sin(pitch)-knee-.3
                target=(height-3.1*step-9*raise_front)/(15*np.hypot(a1,a2))
                angle=np.arcsin(np.clip(target,-.995,.995))-np.arctan2(a2,a1)
                q[leg+"_b"][:,2]=s*(angle-upper-np.radians(96))
    elif k in (2,4):
        heavy=k==4
        drop+=.45*(1-cos(2*a))+walk*(1.75+.8*sin(4*a))
        q["torso"][:,1]+=.095*walk*sin(2*a)
        q["torso"][:,0]+=.024*beat
        q["core"][:,2]+=a if heavy else .15*beat
        q["core"][:,5]-=.5*beat
        for side,s in SIDES:
            arm="arm_"+side
            q[arm][:,0]+=s*walk*.48*sin(2*a)+.06*beat
            q[arm][:,2]-=s*.056*sin(a*2-.5)
            q[arm+"_low"][:,0]-=.14*walk+.04*sin(a*2-1)
            q["panel_"+side][:,0]+=.34*walk*s*sin(2*a-.6)
        if action=="strike":
            q["torso"][:,1]+=.48*wind-.48*hit
            q["torso"][:,0]+=.27*hit
            q["arm_r"][:,0]-=2.22*wind+1.50*hit
            q["arm_r_low"][:,0]-=.79*wind
            q["arm_l"][:,0]+=.42*hit-.48*wind
            q["head"][:,1]-=.65*q["torso"][:,1]
            drop+=2.8*hit
        if action=="cast":
            q["arm_r"][:,0]-=1.06*wind+1.49*hit
            q["arm_r_low"][:,0]-=.93*wind
            q["arm_l"][:,2]-=.51*wind
            q["torso"][:,1]+=.22*wind-.23*hit
            for i in (-1,0,1):
                q[f"finger_r{i}"][:,2]-=i*.43*(wind+hit)
        if action=="slam":
            raise_arms=pulse(t,.04,.34,.43,.56)
            land=pulse(t,.43,.56,.66,.93)
            drop+=8.55*land+2.6*wind
            q["torso"][:,0]+=-.28*raise_arms+.78*land
            q["head"][:,0]+=.22*raise_arms-.43*land
            q["core"][:,5]-=2.5*raise_arms
            for side,s in SIDES:
                q["arm_"+side][:,0]-=2.55*raise_arms+.5*land
                q["arm_"+side][:,2]-=s*.16*raise_arms
                q["arm_"+side+"_low"][:,0]-=.2*raise_arms
    else:
        bank=sin(a)*.58 if action=="bank" else 0
        charge=pulse(t,.06,.35,.43,.71) if action=="cast" else 0
        q["body"][:,4]+=2.6*beat-3*charge
        q["body"][:,0]+=.075*beat+.33*walk-.27*charge
        q["body"][:,2]+=bank
        q["body"][:,1]+=.85*bank
        q["head"][:,2]-=.48*bank
        q["head"][:,0]-=.22*walk
        q["core"][:,2]+=a
        for side,s in SIDES:
            for i in range(6):
                flap=a*(4 if walk else 3)-i*.24
                wing=f"wing_{side}_{i}"
                q[wing][:,2]+=s*(.21*sin(flap)-.32*charge)
                q[wing][:,1]-=s*(.14*cos(flap)+.52*walk)
                q[wing+"_tip"][:,2]+=s*(.18*sin(flap-.95)+.24*charge)
        for i in range(7):
            j=f"tentacle_{i}"
            for idx,name in enumerate((j,j+"_b")):
                q[name][:,0]+=.21*sin(2*a+i*.85-idx*.85)+walk*(.54-.25*idx)
                q[name][:,2]+=.22*cos(a+i*1.1-idx*.8)-bank*.5
    if k not in (1,5):
        q[root][:,4]+=drop
        gait(q,k,root,t,walk,drop,flight,old)
    return q


def tracks(k,data,old=False):
    for action,_,duration in CLIPS[k]:
        t=np.linspace(0,1,round(duration*40)+1)
        q=pose(k,action,t,old)
        curves={}
        for part in data["parts"]:
            name=part["name"]
            if name in q:
                values=q[name]
                rot=Rotation.from_euler("xyz",np.radians(part["rot"])+values[:,:3]).as_quat()
                curves[name]=(values[:,3:]+part["pivot"],rot)
        yield action,t*duration,curves

