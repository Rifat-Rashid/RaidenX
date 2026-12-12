"""Measure the opening Tank 4 shot in Rocky Harbour from the original display list."""
from argparse import ArgumentParser
from hashlib import sha256
import json
from pathlib import Path

from reference_combat_hitboxes import run
from reference_stage1 import ROOT


PROBE = """
levelno = 1;
stop();
var obs=_root.createEmptyMovieClip("__rockyTank",1048000);
obs.tick=0;
obs.onEnterFrame=function()
{
   var g=_root;
   if(g._currentframe==369 && g.ctrl==1)
   {
      g.gotoAndStop("lev3");
      return;
   }
   if(g._currentframe!=375 || g.lv1._currentframe<2 || this.tick>=END_TICK) return;
   if(this.tick==0)
   {
      g.plane._y = START_Y;
      g.bbno = 3;
   }
   DODGE
   TRACTOR_OBSERVER
   var t=g.lv1.planeArray[0];
   var s=this.shot;
   if(s==undefined || this.tick>=299)
   {
      for(var key in g.itemc)
      {
         if(key.substr(0,4)=="shot" && (s==undefined || g.itemc[key].getDepth()>s.getDepth()))
         {
            this.shot=g.itemc[key];
            s=this.shot;
         }
      }
   }
   var b=s.getBounds(g);
   trace("RAIDENX_PROBE,"+[this.tick++,g.lv1._currentframe,g.plane._x,g.plane._y,g.plane.dd,g.ctrl,g.bbno,g.id,t._currentframe,t._x,t._y,t.xp,t.yp,t.rota,s._x,s._y,s._rotation,s.tm,b.xMin,b.yMin,b.xMax,b.yMax,g.dif,g.bspd].join(","));
};
"""

TRACTOR = """
   g.plane.ha._x=1000;
   var tank = this.tractor;
   if(tank==undefined)
   {
      for(var i=0;i<g.lv1.planeArray.length;i++)
      {
         if(g.lv1.planeArray[i]._x==192) this.tractor=g.lv1.planeArray[i];
      }
      tank=this.tractor;
   }
   var left = g.itemc["shot"+(g.id-1)];
   var right = g.itemc["shot"+g.id];
   trace("RAIDENX_PROBE,"+[this.tick++,g.lv1._currentframe,g.plane._x,g.plane._y,tank._currentframe,
       tank._x,tank._y,tank.xp,tank.yp,tank.sr,tank.sc,g.id,left._x,left._y,left._rotation,
       right._x,right._y,right._rotation,left.added,right.added,g.lv1.shotno].join(","));
   return;
"""


def main():
    parser = ArgumentParser(description=__doc__)
    for flag in ("ffdec-jar", "ruffle-dir", "chrome"):
        parser.add_argument("--" + flag, type=Path, required=True)
    parser.add_argument("--swf", type=Path, default=ROOT / "r.swf")
    parser.add_argument("--ship-y", type=int, default=250, choices=(250, 256))
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dodge", action="store_true", help="Move the ship aside after the first launch")
    mode.add_argument("--tractor", action="store_true", help="Displace the hit clip and track the wave 5 tractor")
    args = parser.parse_args()
    digest = sha256(args.swf.read_bytes()).hexdigest()
    if digest != "333887ce6efd88aed74846120f3621c0f58a37cd91cdf448b8411fb7a9456efc":
        raise ValueError("Unexpected SWF")
    ticks = 550 if args.tractor else 335 if args.dodge else 296
    dodge = "if(this.tick==236) g.plane._x=275;" if args.dodge else ""
    probe = PROBE.replace("START_Y", str(args.ship_y)).replace("DODGE", dodge).replace("END_TICK", str(ticks))
    rows = run(args, probe.replace("TRACTOR_OBSERVER", TRACTOR if args.tractor else ""), ticks)
    if len(rows) != ticks or any(r[0] != i or len(r) != (21 if args.tractor else 24) for i, r in enumerate(rows)):
        raise ValueError("Incomplete opening trace")
    if sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Source changed")
    out = ROOT / "reverse_engineering/reference/stage3-tank"
    out.mkdir(exist_ok=True, parents=True)
    data = {"source_sha256": digest, "fields": "tick,wave,x,y,dd,controls,bombs,id,frame,tankX,tankY,"
            "cachedX,cachedY,rotation,shotX,shotY,angle,age,left,top,right,bottom,difficulty,speed", "rows": rows}
    if args.tractor:
        data["fields"] = "tick,wave,x,y,frame,actorX,actorY,cachedX,cachedY,direction,counter,id,lx,ly,lr,rx,ry,rr,leftAdded,rightAdded,shotno"
        (out / f"tractor-{args.ship_y}.json").write_text(json.dumps(data) + "\n", encoding="utf-8")
        print("Tractor", rows[310])
        return
    suffix = "-dodge" if args.dodge else ""
    (out / f"ship-{args.ship_y}{suffix}.json").write_text(json.dumps(data) + "\n", encoding="utf-8")
    print("Shot", next(r for r in rows if r[14] is not None))
    if args.dodge:
        print("Second shot", rows[300])
        return
    print("Hit", next(r for r in rows if r[4]))
    print("Controls closed", next(r for r in rows if not r[5]))


if __name__ == "__main__":
    main()
