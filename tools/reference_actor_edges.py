"""Exercise object hitTest at original enemy detector edges."""
import argparse
from hashlib import sha256
import json
from pathlib import Path
import xml.etree.ElementTree as ET

from prepare_combat_hitboxes import ACTORS, ROOT, extract, placements
from reference_combat_hitboxes import run

PROBE = """
levelno = 1;
stop();
var observer = _root.createEmptyMovieClip("__bossProbe",1048000);
observer.rows = SAMPLES;
observer.phase = 0;
observer.n = 0;
var contact = _root.createEmptyMovieClip("__contact",1048001);
contact.beginFill(0,100);
contact.moveTo(-1,-1);
contact.lineTo(1,-1);
contact.lineTo(1,1);
contact.lineTo(-1,1);
contact.lineTo(-1,-1);
contact.endFill();
observer.onEnterFrame = function()
{
    if(this.n >= this.rows.length || _root._currentframe != 369 || _root.ctrl != 1) return;
    var row = this.rows[this.n];
    if(this.phase == 0)
    {
        _root.pause = 1;
        this.actor = _root.lv1.attachMovie(row[2],"__boss",30000);
        this.actor.gotoAndStop(row[1]);
        this.phase = 1;
        return;
    }
    var outer = this.actor.fly;
    var inner = outer.fly;
    if(this.phase == 1)
    {
        if(row.length > 5)
        {
            this.actor._x = row[5];
            this.actor._y = row[6];
        }
        inner.gotoAndStop(row[3]);
        this.phase = 2;
        return;
    }
    var box = undefined;
    for(var key in inner)
    {
        var child = inner[key];
        if(typeof child == "movieclip" && child.getDepth() == row[4]-16384) box = child;
    }
    var b = box.getBounds(_root);
    var result = [row[0],row[1],this.actor._currentframe,this.actor._x,this.actor._y,outer._x,outer._y,
                  b.xMin,b.yMin,b.xMax,b.yMax];
    var dot = _root.__contact;
    for(var edge = 0; edge < 4; edge++)
    {
        for(var step = 0; step <= 1; step++)
        {
            var gap = 1 + step / 20;
            var x = edge == 0 ? b.xMin-gap : (edge == 2 ? b.xMax+gap : (b.xMin+b.xMax)/2);
            var y = edge == 1 ? b.yMin-gap : (edge == 3 ? b.yMax+gap : (b.yMin+b.yMax)/2);
            // AVM1 truncates coordinate writes. Avoid landing just short of an integer twip.
            dot._x = (Math.round(x*20) + (x < 0 ? -0.1 : 0.1))/20;
            dot._y = (Math.round(y*20) + (y < 0 ? -0.1 : 0.1))/20;
            var actual = dot.getBounds(_root);
            var measured = edge == 0 ? b.xMin-actual.xMax : (edge == 2 ? actual.xMin-b.xMax :
                           (edge == 1 ? b.yMin-actual.yMax : actual.yMin-b.yMax));
            if(Math.round(measured*20) != step) result.push(-1);
            result.push(box.hitTest(dot) ? 1 : 0);
        }
    }
    trace("RAIDENX_PROBE," + result.join(","));
    this.actor.removeMovieClip();
    this.n++;
    this.phase = 0;
};
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", required=True, type=Path)
    parser.add_argument("--ruffle-dir", required=True, type=Path)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--swf", type=Path, default=ROOT / "r.swf")
    parser.add_argument("--group", choices=("forest", "basalt", "later"), default="forest")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.output is None:
        folder = {"forest": "stage1-boss-edges", "basalt": "stage2-actor-edges",
                  "later": "later-actor-edges"}[args.group]
        args.output = ROOT / "reverse_engineering/reference" / folder / "poses.json"
    digest = sha256(args.swf.read_bytes()).hexdigest()
    if digest != "333887ce6efd88aed74846120f3621c0f58a37cd91cdf448b8411fb7a9456efc":
        raise ValueError("Unexpected source SWF")
    fixtures = []
    source = ET.parse(ROOT / "reverse_engineering/structure.xml").getroot()
    tags = source.find("tags")
    linkages = {actor["symbol"]: actor["linkage"] for actor in extract(source)}
    stages = {"forest": (1,), "basalt": (2,), "later": range(3, 9)}[args.group]
    for actor in ACTORS:
        if actor.stage not in stages:
            continue
        node = next(t for t in tags if t.get("spriteId") == str(actor.symbol))
        seen = set()
        for frame, clip in enumerate(placements(node.find("subTags"), actor.outer_depth), 1):
            if not clip or frame < actor.active:
                continue
            if actor.name in ("MTANK", "PILLAR", "SUBMTANK") and frame > 60:
                continue
            if clip.matrix not in seen:
                if actor.stage > 1 and len(seen) >= 6 and actor.symbol not in (546, 586, 840, 841, 842, 843):
                    continue
                row = [actor.symbol, frame, linkages[actor.symbol], actor.collider_frame, actor.collider_depth]
                if actor.stage > 1:
                    row += [150, 100 + len(seen)]
                fixtures.append(row)
                seen.add(clip.matrix)
    rows = run(args, PROBE.replace("SAMPLES", json.dumps(fixtures)), len(fixtures))
    if [r[:2] for r in rows] != [f[:2] for f in fixtures]:
        raise ValueError("Missing or reordered poses")
    # Sprite 855 installs its detector on frame 11 and immediately jumps to frame 22.
    redirects = {(855, 11): 22}
    if any(len(r) != 19 or redirects.get((r[0], r[1]), r[1]) != r[2] or None in r for r in rows):
        raise ValueError("Unexpected pose, detector or contact probe placement")
    if any(r[11:] != [1, 0] * 4 for r in rows):
        raise ValueError("Object hitTest disagrees with one or more measured edges")
    if sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Source changed")
    data = {"source_sha256": digest, "columns": "symbol,requested,frame,x,y,flyX,flyY,left,top,right,bottom,"
            "leftTouch,leftGap,topTouch,topGap,rightTouch,rightGap,bottomTouch,bottomGap", "rows": rows}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(data) + "\n", encoding="utf-8")
    print(len(rows), "placements,", sum(r[11:] == [1, 0] * 4 for r in rows), "with all four edges confirmed")


if __name__ == "__main__":
    main()
