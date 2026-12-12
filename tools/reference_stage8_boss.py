"""Capture the original Raiden HQ encounter and Results handoff in Ruffle."""

import argparse
from functools import partial
import hashlib
from http.server import ThreadingHTTPServer
from itertools import groupby
import json
from pathlib import Path
import re
import shutil
import struct
import subprocess
import tempfile
from threading import Thread

from playwright.sync_api import sync_playwright

import reference_stage1 as base
from reference_stage2_boss import linkage_ids
from reference_stage6_boss import SHOT_POOL_FIELDS, SHOT_POOL_PROBE, instrument_pool


ROOT_PROBE = """levelno = 1;
stop();
if(_root.__hq == undefined)
{
var probe = _root.createEmptyMovieClip("__hq",1048000);
probe.mode = 0;
probe.clock = -1;
probe.pulse = 0;
probe.readyTicks = 0;
probe.tankWrecks = [];
probe.writeHealth = function(symbol, actor, hp)
{
   actor.fly.hp = hp;
   trace("RAIDENX_HQ_HP," + [this.clock,symbol,actor._currentframe,actor.fixtureAge,hp].join(","));
};
probe.actor = function(symbol, boss)
{
   if(boss == undefined) return;
   trace("RAIDENX_HQ_ACTORS," + [this.clock,symbol,boss._currentframe,boss._x,boss._y,boss.xp,boss.yp,
      boss.fly._currentframe,boss.fly.hp,boss.fly.fly._currentframe,boss.fly.fly.fly._currentframe,boss.gone,
      boss.fixtureAge,boss.tm,boss.total,boss._rotation,boss.rota,boss.sc,boss.rt,boss.sc1,boss.sc2,boss.sc3,boss.sc4,
      boss.count1,boss.count2,boss.adelay1,boss.adelay2].join(","));
};
probe.tank = function(tank)
{
   if(tank == undefined) return;
   trace("RAIDENX_HQ_TANKS," + [this.clock,tank.getDepth(),tank._currentframe,tank._x,tank._y,tank.xp,tank.yp,
      tank.fly._currentframe,tank.gone,tank.rota,tank.sc].join(","));
};
probe.onEnterFrame = function()
{
   var game = _root;
   var rootFrame = game._currentframe;
   if(this.pulse++ % 20 == 0)
      trace("RAIDENX_HQ_STATUS," + [rootFrame,game.ctrl,this.mode].join(","));
   if(this.mode == 0 && rootFrame == 369 && game.ctrl == 1 && (Key.isDown(49) || Key.isDown(50)))
   {
      this.earlyLethal = Key.isDown(50);
      this.mode = 1;
      game.gotoAndStop("lev8");
      return;
   }
   if(this.mode < 1 || this.mode > 2) return;
   var wave = game.lv1;
   if(this.mode == 1)
   {
      if(rootFrame != 390 || wave._currentframe < 2 || game.ctrl != 1 || ++this.readyTicks < 8) return;
      this.mode = 2;
      game.plane._x = this.fighterShipX == undefined ? 277 : this.fighterShipX;
      game.plane._y = 337;
      game.plane.ha._x = -10000;
      this.background._y = -494.95;
      this.waveClock.count = 0;
      game.id = Math.max(game.id,1000);
      wave.gotoAndStop(182);
   }
   if(rootFrame != 390 && rootFrame != 393 && !(rootFrame == 369 && game.missionno == 2)) return;
   this.clock++;
   var a = wave.grn.boss8;
   var b = wave.grn.boss8b;
   var c = wave.grn.boss8c;
   if(rootFrame == 390)
   {
      game.plane.ha._x = -10000;
      if(a.gone == 0 && a.fixtureAge >= 135 && this.aHalf == undefined)
      {
         this.aHalf = this.clock;
         this.writeHealth(986,a,game.dif * 1000);
      }
      if(a.gone == 0 && a.fixtureAge >= (this.earlyLethal ? 195 : 606) && this.aEnd == undefined)
      {
         this.aEnd = this.clock;
         this.writeHealth(986,a,0);
      }
      if(!this.earlyLethal && b.gone == 0 && b.fixtureAge >= 140 && this.bHalf == undefined)
      {
         this.bHalf = this.clock;
         this.writeHealth(991,b,game.dif * 1500);
      }
      if(b.gone == 0 && b.fixtureAge >= (this.earlyLethal ? 18 : 625) && this.bEnd == undefined)
      {
         this.bEnd = this.clock;
         this.writeHealth(991,b,0);
      }
      if(!this.earlyLethal && c.gone == 0 && c.fixtureAge >= 462 && this.cHalf == undefined)
      {
         this.cHalf = this.clock;
         this.writeHealth(994,c,5000);
      }
      if(c.gone == 0 && c.fixtureAge >= (this.earlyLethal ? 24 : 940) && this.cEnd == undefined)
      {
         this.cEnd = this.clock;
         this.writeHealth(994,c,0);
      }
      this.actor(986,a);
      this.actor(991,b);
      this.actor(994,c);
      this.tank(wave.rtanks.tank1);
      this.tank(wave.rtanks.tank2);
      for(var slot = 1; slot <= 2; slot++)
      {
         var wreck = this.tankWrecks[slot];
         if(wreck != undefined && wreck._currentframe != undefined)
            trace("RAIDENX_HQ_TANK_WRECKS," + [this.clock,slot,wreck.getDepth(),wreck._x,wreck._y].join(","));
      }
   }
   var endingMenu;
   if(rootFrame == 393 && game.manim._currentframe == 1428)
   {
      endingMenu = game.manim.getInstanceAtDepth(-15110);
      if(endingMenu == undefined)
      {
         for(var name in game.manim)
         {
            var candidate = game.manim[name];
            if(typeof candidate == "movieclip" && candidate._totalframes == 8 && candidate.confirm != undefined)
               endingMenu = candidate;
         }
      }
   }
   trace("RAIDENX_PROBE," + [this.clock,wave._currentframe,game.scroll,this.background._y,this.background._currentframe,
      this.background.getDepth(),wave.d,this.waveClock.count,wave.shotno,game.score,game.el.ebonus._currentframe,
      game.plane._x,game.plane._y,game.ctrl,game.bbno,game.credit,rootFrame,game.levelno,game.galaxybg._currentframe,
      wave.bossdead,wave.p1dead,wave.bossastgen._currentframe,game.back._y,game.back.getDepth(),
      wave.grn.lastbox._currentframe,game.itemno,game.busedno,game.missionno,game.manim._currentframe,
      game.manim.bonusadded,endingMenu._currentframe,game.sctrl.bgMusic.position,game.sctrl.bgMusic.duration,
      game.gvc,game.gls,game.gps,game.mnc,game.mhm,game.plane._currentframe,wave.dgshoot].join(","));
   if(rootFrame == 369 && game.missionno == 2) this.mode = 3;
};
}
"""

DIAMOND_PICKUP_PROBE = """
probe.diamonds = {};
probe.pickups = {};
probe.pickupLabels = {};
probe.pickupSymbols = {};
probe.pickupAttempts = {};
probe.observeDiagnostic = function(game)
{
   var tick = this.clock;
   for(var id in this.diamonds)
   {
      var diamond = this.diamonds[id];
      if(diamond._currentframe == undefined) continue;
      trace("RAIDENX_HQ_DIAMOND_STATES," + [tick,id,diamond._currentframe,diamond._x,diamond._y,diamond.xp,diamond.yp,
         diamond.fly._currentframe,diamond.fly.hp,diamond.gone,diamond.sc,diamond.del,diamond.rt,diamond.rota,
         diamond.fly.fly.fly._rotation].join(","));
   }
   var moved = false;
   for(var id in this.pickups)
   {
      var motion = this.pickups[id];
      var item = motion._parent;
      if(item._currentframe == undefined) continue;
      var label = this.pickupLabels[id];
      var symbol = this.pickupSymbols[id];
      trace("RAIDENX_HQ_PICKUP_STATES," + [tick,symbol,id,item._currentframe,label._currentframe,item._x,item._y,
         motion._rotation,motion.turning,motion.xSpeed,motion.ySpeed,motion.sc,game.el.ebonus.ct].join(","));
      if(this.collectPickups && !moved && this.pickupAttempts[id] == undefined && motion.sc >= 15 && item._y >= 0)
      {
         var point = {x: 0, y: 0};
         item.localToGlobal(point);
         game.plane.globalToLocal(point);
         game.plane.ha2._x = point.x;
         game.plane.ha2._y = point.y;
         this.pickupAttempts[id] = tick;
         moved = true;
         trace("RAIDENX_HQ_PICKUP_INTERVENTIONS," + [tick,symbol,id,point.x,point.y].join(","));
      }
   }
   if(this.collectPickups && !moved)
   {
      game.plane.ha2._x = 0;
      game.plane.ha2._y = 0;
   }
};
"""

FIELDS = (
    "tick", "wave", "scroll", "background_y", "background_frame", "background_depth", "wave_delay", "wave_clock",
    "shot_pool", "score", "results_frame", "ship_x", "ship_y", "controls", "bombs", "credits", "root_frame", "level",
    "galaxy_frame", "boss_dead", "p1_dead", "emitter_frame", "named_background_y", "named_background_depth",
    "last_box_frame", "items_collected", "bombs_used", "mission", "ending_frame", "ending_bonus_added",
    "ending_menu_frame", "audio_ms", "audio_duration_ms", "vulcan_power", "laser_power", "plasma_power",
    "nuclear_power", "homing_power", "ship_frame", "diamond_shot_draw",
)
GROUP_FIELDS = {
    "actors": ("tick", "symbol", "boss_frame", "x", "y", "xp", "yp", "hp_frame", "hp", "detector_parent_frame",
               "hull_frame", "gone", "age", "drop_timer", "drop_limit", "rotation", "aim", "spin_clock",
               "spin_rotation", "sc1", "sc2", "sc3", "sc4", "tank1_clock", "tank2_clock", "tank1_enabled",
               "tank2_enabled"),
    "casts": ("tick", "symbol", "boss_frame", "boss_age", "attachment_symbol", "id", "x", "y", "direction",
              "linkage", "detail"),
    "detectors": ("tick", "symbol", "boss_frame", "boss_age", "detector_parent_frame", "hp", "x_min", "y_min",
                  "x_max", "y_max", "rotation", "scroll", "ship_ram"),
    "awards": ("tick", "symbol", "boss_frame", "boss_age", "score_before", "score_after", "combo", "x", "y"),
    "hp": ("tick", "symbol", "boss_frame", "boss_age", "hp"),
    "audio": ("tick", "symbol", "boss_frame", "boss_age"),
    "tanks": ("tick", "slot", "frame", "x", "y", "xp", "yp", "hp_frame", "gone", "rotation", "shot_clock"),
    "tank_births": ("tick", "slot", "x", "y"),
    "tank_shots": ("tick", "slot", "frame", "id", "x", "y", "direction"),
    "tank_audio": ("tick", "slot", "frame"),
    "tank_requests": ("tick", "symbol", "boss_age", "slot", "x"),
    "tank_detectors": ("tick", "slot", "frame", "hp_frame", "detector_parent_frame", "hp", "xp", "yp",
                       "target_rotation", "rotation_before", "turning_before", "rotation_after", "turning_after",
                       "x_min", "y_min", "x_max", "y_max"),
    "tank_borders": ("tick", "slot", "frame", "x", "y", "xp", "yp", "x_min", "y_min", "x_max", "y_max"),
    "tank_defeats": ("tick", "slot", "frame", "wreck_id", "xp", "yp", "score_before", "score_after"),
    "tank_wrecks": ("tick", "slot", "depth", "x", "y"),
    "fighter_births": ("tick", "id", "original_x", "effective_x", "y", "barrel_rotation", "leave"),
    "fighter_sequence": ("tick", "id", "event", "frame"),
    "fighter_moves": ("tick", "id", "frame", "outer_x", "outer_y", "offset_x", "offset_y", "xp", "yp",
                      "old_rotation", "speed", "x_min", "y_min", "x_max", "y_max"),
    "fighter_turns": ("tick", "id", "frame", "target", "new_rotation", "turning", "leave"),
    "fighter_borders": ("tick", "id", "frame", "side", "x_min", "y_min", "x_max", "y_max"),
    "stage_diamond_draws": ("tick", "wave", "raw_draw", "gate"),
    "diamond_births": ("tick", "id", "x", "y", "raw_delay", "delay"),
    "diamond_rolls": ("tick", "id", "frame", "xp", "yp", "raw_delay", "delay", "raw_angle", "angle", "gate", "aim"),
    "diamond_gate_checks": ("tick", "id", "frame", "xp", "yp", "gate", "aim"),
    "diamond_order": ("tick", "event", "id", "gate"),
    "diamond_states": ("tick", "id", "frame", "x", "y", "xp", "yp", "hp_frame", "hp", "gone", "shot_clock",
                       "shot_delay", "angle", "aim", "art_rotation"),
    "pickup_loads": ("tick", "symbol", "id", "x", "y", "accel_draw", "drag_x_draw", "drag_y_draw", "turn_draw",
                     "accel", "drag_x", "drag_y", "turn_speed"),
    "pickup_labels": ("tick", "id", "raw_draw", "frame"),
    "pickup_states": ("tick", "symbol", "id", "frame", "label_frame", "x", "y", "rotation", "turning", "vx", "vy",
                      "age", "results_gate"),
    "pickup_contacts": ("tick", "symbol", "id", "label_frame", "color", "x", "y", "items_before", "items_after",
                        "vulcan", "laser", "plasma", "credits", "score"),
    "pickup_interventions": ("tick", "symbol", "id", "collector_x", "collector_y"),
    "pickup_credit": ("tick", "id", "credit_before", "credit_after", "score_before", "score_after"),
    "shot_pool": SHOT_POOL_FIELDS,
    "crystal_emitter": ("tick", "mode", "id", "delay"),
    "crystals": ("tick", "id", "raw_x", "x", "y", "width", "height", "vx", "vy", "hp"),
    "wave_casts": ("tick", "wave", "attachment_symbol", "id", "x", "y", "linkage"),
    "world_shots": ("tick", "symbol", "depth", "frame", "id", "x", "y", "direction", "linkage", "attachment_symbol"),
    "backdrop": ("tick", "frame", "y", "named_y", "scroll"),
    "flow": ("tick", "wave", "clock", "scroll"),
}
BOSSES = {986: "DefineSprite_986_boss8", 991: "DefineSprite_991_boss8b", 994: "DefineSprite_994_boss8c"}
HEALTH = {986: 985, 991: 990, 994: 993}
BACKGROUND = Path("DefineSprite_1709/frame_1/DoAction.as")
BACKDROP_STOP = Path("DefineSprite_1709/frame_2/DoAction.as")
WAVE_CLOCK = Path("DefineSprite_1658/frame_1/DoAction.as")
HQ_WAVE_START = Path("DefineSprite_1712/frame_1/DoAction.as")
GUN_MOVER = Path("DefineSprite_296_gup/frame_1/PlaceObject2_82_1")
GUN_LABEL = Path("DefineSprite_295/frame_1/DoAction.as")
CREDIT_MOVER = Path("DefineSprite_874_1up/frame_1/PlaceObject2_82_1")
CREDIT_LABEL = Path("DefineSprite_874_1up/frame_1/PlaceObject2_873_3/CLIPACTIONRECORD onClipEvent(enterFrame).as")
CREDIT_AWARD = Path("DefineSprite_873/frame_7/DoAction.as")
TANK = Path("DefineSprite_1006_rtank2/frame_1/DoAction.as")
TANK_EXIT = Path("DefineSprite_1006_rtank2/frame_31/PlaceObject2_1005_2/CLIPACTIONRECORD onClipEvent(enterFrame).as")
TANK_DEFEAT = Path("DefineSprite_1005/frame_6/DoAction.as")
FIGHTER_MOVER = Path("DefineSprite_966_fly5/frame_1/PlaceObject2_82_10/CLIPACTIONRECORD onClipEvent(enterFrame).as")
CRYSTAL_EMITTER = Path("DefineSprite_1710/frame_1/DoAction.as")
CRYSTAL = Path("DefineSprite_973_crystal/frame_1/DoAction.as")
CAST = re.compile(r'(\s*)(?:_root|_loc1_)\.(?:itemc|debris|lv1\.grn)\.attachMovie\(("[-\w]+"|_loc1_\.ictrl\.ty)[^;]+;')
SUPPORT = re.compile(r'(\s*)_loc1_\.lv1\.rtanks\.attachMovie\("rtank2","tank([12])",\d+,initObject\);')
WAVE_CAST = re.compile(r'(\s*)(?:sky|grn|air|_root\.el)\.attachMovie\(("[-\w]+")([^;]+);')
HTML = base.HTML.replace(
    "window.stageTrace = [];",
    "window.stageTrace = []; window.hq = {status: [], " + ", ".join(f"{name}: []" for name in GROUP_FIELDS) + "};",
).replace(
    "    if (text.startsWith('RAIDENX_PROBE,')) {",
    """    const [kind, ...values] = text.split(',');
    if (kind.startsWith('RAIDENX_HQ_')) {
      const group = kind.slice('RAIDENX_HQ_'.length).toLowerCase();
      const linkage = {casts: 8, wave_casts: 5, world_shots: 8}[group];
      window.hq[group].push(values.map((value, index) =>
        index === linkage || group === 'shot_pool' && (index === 1 || index === 18) ? value :
        value === '' || !Number.isFinite(Number(value)) ? null : Number(value)));
    }
    if (text.startsWith('RAIDENX_PROBE,')) {""",
)


def marker(group, fields):
    return ('if(_root.__hq.mode == 2) { '
            f'trace("RAIDENX_HQ_{group.upper()}," + [_root.__hq.clock,{fields}].join(",")); }}')


def cast_marker(match, symbol, boss):
    indent, linkage = match.groups()
    details = {"boss8b": "2", "boss8c": "1", "pdebris": "initObject.lty", "combo": "initObject.combono"}
    detail = details.get(linkage.strip('"'), "undefined")
    fields = (f"{symbol},{boss}._currentframe,{boss}.fixtureAge,_root.id,initObject._x,initObject._y,"
              f"initObject._rotation,{linkage},{detail}")
    return match.group() + indent + marker("casts", fields)


def instrument_diamond(action):
    delay = "del = Math.random() * 60 + 60;"
    first_delay = "var firstDelayDraw = Math.random();\ndel = firstDelayDraw * 60 + 60;"
    birth = marker("diamond_births", "this.getDepth(),_X,_Y,firstDelayDraw,del")
    order = marker("diamond_order", "1,this.getDepth(),_root.lv1.dgshoot")
    action = action.replace(delay, first_delay + "\nif(_root.__hq.mode == 2) _root.__hq.diamonds[this.getDepth()] = this;\n"
                            + birth + "\n" + order, 1)
    gate_order = marker("diamond_order", "2,this.getDepth(),_root.lv1.dgshoot")
    action = action.replace("         sc++;", "         " + gate_order + "\n         sc++;")
    replacement = ("var delayDraw = Math.random();\n            del = delayDraw * 60 + 60;\n"
                   "            var angleDraw = Math.random();\n            rt = angleDraw * 360;")
    roll = marker("diamond_rolls", "this.getDepth(),_currentframe,xp,yp,delayDraw,del,angleDraw,rt,_root.lv1.dgshoot,rota")
    roll_order = marker("diamond_order", "3,this.getDepth(),_root.lv1.dgshoot")
    action = action.replace(delay + "\n            rt = Math.random() * 360;", replacement + "\n            "
                            + roll + "\n            " + roll_order)
    gate = "         if(_loc1_.lv1.dgshoot == 1)\n         {"
    fired = marker("diamond_gate_checks", "this.getDepth(),_currentframe,xp,yp,_root.lv1.dgshoot,rota")
    fired_order = marker("diamond_order", "4,this.getDepth(),_root.lv1.dgshoot")
    return action.replace(gate, gate + "\n            " + fired + "\n            " + fired_order)


def instrument_pickups(repository, write):
    for symbol, folder in ((296, GUN_MOVER), (874, CREDIT_MOVER)):
        path = folder / "CLIPACTIONRECORD onClipEvent(load).as"
        action = (repository / path).read_text(encoding="utf-8")
        end = "   ySpeed = 0;"
        if action.count(end) != 1:
            raise ValueError(f"Missing source pickup initialization for {symbol}")
        register = (f"   if(_root.__hq.mode == 2)\n   {{\n"
                    f"      _root.__hq.pickups[_parent.getDepth()] = this;\n"
                    f"      _root.__hq.pickupSymbols[_parent.getDepth()] = {symbol};\n   }}")
        draws = ("accel - 3,spdx * 2 - 6,spdy * 2 - 6,turnSpeed * 2 - 5"
                 if symbol == 296 else "undefined,undefined,undefined,undefined")
        drag = "spdx,spdy" if symbol == 296 else "3,3"
        fields = f"{symbol},_parent.getDepth(),_parent._x,_parent._y,{draws},accel,{drag},turnSpeed"
        write(path, action.replace(end, end + "\n" + register + "\n   " + marker("pickup_loads", fields)))

    action = (repository / GUN_LABEL).read_text(encoding="utf-8")
    begin = "gotoAndPlay(random(360) + 2);"
    if action.count(begin) != 1:
        raise ValueError("Missing source gun pickup label draw")
    registration = "if(_root.__hq.mode == 2) _root.__hq.pickupLabels[_parent.getDepth()] = this;"
    write(GUN_LABEL, action.replace(begin, "var draw = random(360);\n" + registration + "\n"
          + marker("pickup_labels", "_parent.getDepth(),draw,draw + 2") + "\ngotoAndPlay(draw + 2);"))
    for frame, child, color in ((2, 282, 1), (122, 286, 2), (242, 290, 3)):
        path = Path(f"DefineSprite_295/frame_{frame}/PlaceObject2_{child}_1/CLIPACTIONRECORD onClipEvent(enterFrame).as")
        action = (repository / path).read_text(encoding="utf-8")
        update = "      _root.itemno++;"
        ending = "      _parent.gotoAndStop(363);"
        fields = (f"296,item.getDepth(),labelBefore,{color},item._x,item._y,itemsBefore,_root.itemno,"
                  "_root.gvc,_root.gls,_root.gps,_root.credit,_root.score")
        action = action.replace(update, "      var item = _parent._parent;\n"
                                "      var labelBefore = _parent._currentframe;\n"
                                "      var itemsBefore = _root.itemno;\n" + update)
        write(path, action.replace(ending, "      " + marker("pickup_contacts", fields) + "\n" + ending))

    action = (repository / CREDIT_LABEL).read_text(encoding="utf-8")
    register = "   if(_root.__hq.mode == 2) _root.__hq.pickupLabels[_parent.getDepth()] = this;"
    fields = ("874,_parent.getDepth(),_currentframe,4,_parent._x,_parent._y,itemsBefore,_root.itemno,"
              "_root.gvc,_root.gls,_root.gps,_root.credit,_root.score")
    action = action.replace("onClipEvent(enterFrame){", "onClipEvent(enterFrame){\n" + register)
    write(CREDIT_LABEL, action.replace("      _root.itemno++;", "      var itemsBefore = _root.itemno;\n"
          "      _root.itemno++;\n      " + marker("pickup_contacts", fields)))
    action = (repository / CREDIT_AWARD).read_text(encoding="utf-8")
    award = marker("pickup_credit", "_parent.getDepth(),creditBefore,_root.credit,scoreBefore,_root.score")
    write(CREDIT_AWARD, "var creditBefore = _root.credit;\nvar scoreBefore = _root.score;\n"
          + action.replace("_parent.removeMovieClip();", award + "\n_parent.removeMovieClip();"))


def instrument(source, target, ffdec, scratch, original_header, original_tags, links, tank_diagnostic, fighter_seeds,
               fighter_ship_x, diamond_pickup_diagnostic, collect_pickups):
    scripts = scratch / "export" / "scripts"
    repository = base.ROOT / "reverse_engineering" / "actionscript" / "scripts"

    def write(path, action):
        destination = scripts / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    root = ROOT_PROBE
    if fighter_seeds is not None:
        root += f"_root.__hq.fighterSeeds = {json.dumps(fighter_seeds)};\n"
        root += f"_root.__hq.fighterShipX = {fighter_ship_x};\n"
    if diamond_pickup_diagnostic:
        root = root.replace("      this.actor(986,a);", "      this.observeDiagnostic(game);\n      this.actor(986,a);")
        root += DIAMOND_PICKUP_PROBE + f"probe.collectPickups = {str(collect_pickups).lower()};\n"
        root += SHOT_POOL_PROBE.replace("RAIDENX_ASTEROID_", "RAIDENX_HQ_")
        instrument_pickups(repository, write)

        def write_pool(path, action):
            write(path, action.replace("__asteroidBoss", "__hq"))

        instrument_pool(repository, write_pool)
        action = (repository / HQ_WAVE_START).read_text(encoding="utf-8")
        draw = "      dgshoot = Math.round(Math.random() * 0.5025);"
        recorded_draw = ("      var diamondRandom = Math.random();\n"
                         "      dgshoot = Math.round(diamondRandom * 0.5025);\n      "
                         + marker("stage_diamond_draws", "_currentframe,diamondRandom,dgshoot") + "\n      "
                         + marker("diamond_order", "0,undefined,dgshoot"))
        write(HQ_WAVE_START, action.replace(draw, recorded_draw))
    write("frame_369/DoAction.as", root)
    for symbol, folder in BOSSES.items():
        path = Path(folder) / "frame_1/DoAction.as"
        action = (repository / path).read_text(encoding="utf-8")
        active = "   if(_loc1_.pause == 0 && gone == 0)\n   {"
        if action.count(active) != 1:
            raise ValueError(f"Missing original active callback for {symbol}")
        marked = "fixtureAge = 0;\n" + action.replace(active, active + "\n      fixtureAge++;")
        marked = CAST.sub(lambda match: cast_marker(match, symbol, "this"), marked)
        marked = SUPPORT.sub(lambda match: match.group() + match[1] +
                             marker("tank_requests", f"{symbol},fixtureAge,{match[2]},initObject._x"), marked)
        marked = re.sub(r"(\s*)bsound\.start\(0,0\);", lambda match: match.group() + match[1] +
                        marker("audio", f"{symbol},_currentframe,fixtureAge"), marked)
        write(path, marked)

        for frame in (1, 6):
            path = Path(f"DefineSprite_{HEALTH[symbol]}/frame_{frame}/DoAction.as")
            action = (repository / path).read_text(encoding="utf-8")
            marked = CAST.sub(lambda match: cast_marker(match, symbol, "_parent"), action)
            if frame == 6:
                score = re.search(r"^_root\.score \+= [^;]+;", marked, re.MULTILINE)
                if not score:
                    raise ValueError(f"Missing defeat score action for {symbol}")
                combo = "combo" if symbol != 991 else "undefined"
                fields = f"{symbol},_parent._currentframe,_parent.fixtureAge,previousScore,_root.score,{combo},_parent.xp,_parent.yp"
                marked = (marked[:score.start()] + "var previousScore = _root.score;\n" + score.group()
                          + "\n" + marker("awards", fields) + "\n" + marked[score.end():])
            write(path, marked)

    for detector, owners in ((12, (986,)), (133, (991, 994))):
        path = Path(f"DefineSprite_{detector}/frame_1/DoAction.as")
        action = (repository / path).read_text(encoding="utf-8")
        trigger = "   if(_loc1_.pause == 0)\n   {"
        if action.count(trigger) != 1:
            raise ValueError(f"Missing original detector callback {detector}")
        clips = {986: "boss8", 991: "boss8b", 994: "boss8c"}
        predicates = "\n      ".join(f"if(boss == _root.lv1.grn.{clips[owner]}) symbol = {owner};"
                                     for owner in owners)
        fields = ("symbol,boss._currentframe,boss.fixtureAge,_parent._currentframe,boss.fly.hp,"
                  "bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax,boss._rotation,_root.scroll,"
                  "(hitTest(_loc1_.plane.ha) ? 1 : 0)")
        marked = action.replace(trigger, trigger + f"""
      var boss = _parent._parent._parent;
      var symbol = 0;
      {predicates}
      if(symbol != 0 && _root.__hq.mode == 2)
      {{
         var bounds = this.getBounds(_root);
         {marker("detectors", fields)}
      }}""")
        if detector == 12 and tank_diagnostic:
            turn = "      _loc2_._parent._parent.rota += turning;"
            if marked.count(turn) != 1:
                raise ValueError("Missing original tank turret acceleration")
            marked = marked.replace(trigger, trigger + """
      var oldRotation = _loc2_._parent._parent.rota;
      var oldTurning = turning;""")
            fields = ("boss.getDepth(),boss._currentframe,boss.fly._currentframe,_parent._currentframe,boss.fly.hp,"
                      "boss.xp,boss.yp,targetTheta,oldRotation,oldTurning,boss.rota,turning,"
                      "tankBounds.xMin,tankBounds.yMin,tankBounds.xMax,tankBounds.yMax")
            marked = marked.replace(turn, turn + f"""
      if(boss == _root.lv1.rtanks.tank1 || boss == _root.lv1.rtanks.tank2)
      {{
         var tankBounds = this.getBounds(_root);
         {marker("tank_detectors", fields)}
      }}""")
        write(path, marked)

    write(BACKGROUND, "_root.__hq.background = this;\n" + (repository / BACKGROUND).read_text(encoding="utf-8"))
    write(BACKDROP_STOP, marker("backdrop", "2,_y,_root.back._y,_root.scroll") + "\n"
          + (repository / BACKDROP_STOP).read_text(encoding="utf-8"))
    write(WAVE_CLOCK, "if(_root._currentframe == 390) _root.__hq.waveClock = this;\n"
          + (repository / WAVE_CLOCK).read_text(encoding="utf-8"))

    action = (repository / TANK).read_text(encoding="utf-8")
    marked = CAST.sub(lambda match: match.group() + match[1] + marker(
        "tank_shots", "this.getDepth(),_currentframe,_root.id,initObject._x,initObject._y,initObject._rotation"), action)
    marked = marked.replace("bsound.start(0,0);", "bsound.start(0,0);\n            "
                            + marker("tank_audio", "this.getDepth(),_currentframe"))
    write(TANK, marked.replace("_Y = 300;", "_Y = 300;\n" + marker("tank_births", "this.getDepth(),_x,_y")))
    if tank_diagnostic:
        action = (repository / TANK_EXIT).read_text(encoding="utf-8")
        exit_action = "      _parent.gotoAndStop(92);"
        fields = ("_parent.getDepth(),_parent._currentframe,_parent._x,_parent._y,_parent.xp,_parent.yp,"
                  "bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax")
        write(TANK_EXIT, action.replace(exit_action, "      var bounds = this.getBounds(_root);\n      "
              + marker("tank_borders", fields) + "\n" + exit_action))
        action = (repository / TANK_DEFEAT).read_text(encoding="utf-8")
        points = re.search(r"^_root\.score \+= [^;]+;", action, re.MULTILINE)
        if not points:
            raise ValueError("Missing original tank defeat score action")
        fields = "_parent.getDepth(),_parent._currentframe,_root.id,_parent.xp,_parent.yp,previousScore,_root.score"
        write(TANK_DEFEAT, action[:points.start()] + "var previousScore = _root.score;\n" + points.group() + "\n"
              + marker("tank_defeats", fields) + "\nif(_root.__hq.mode == 2)\n"
              + '   _root.__hq.tankWrecks[_parent.getDepth()] = _root.debris["debris" + _root.id];\n'
              + action[points.end():])

    action = (repository / CRYSTAL_EMITTER).read_text(encoding="utf-8")
    action = action.replace("delay = random(7) + 1;", "delay = random(7) + 1;\n"
                            + marker("crystal_emitter", "0,undefined,delay"))
    crystal = '_loc1_.lv1.air.attachMovie("crystal","en" + _loc1_.id,_loc1_.id);'
    write(CRYSTAL_EMITTER, action.replace(crystal, crystal + "\n         "
          + marker("crystal_emitter", "1,_loc1_.id,delay")))
    action = (repository / CRYSTAL).read_text(encoding="utf-8")
    action = action.replace("_X = Math.random() * 200 + 50;",
                            "var fixtureRawX = Math.random() * 200 + 50;\n_X = fixtureRawX;")
    write(CRYSTAL, action.replace("maxhp = hp;", "maxhp = hp;\n" + marker(
        "crystals", "this.getDepth(),fixtureRawX,_x,_y,_width,_height,xspd,yspd,hp")))

    for frame in range(182, 193):
        for path in (repository / f"DefineSprite_1712/frame_{frame}").glob("*.as"):
            action = path.read_text(encoding="utf-8")
            marked = action
            if path.name == "DoAction.as":
                marked = marker("flow", f"{frame},_root.__hq.waveClock.count,_root.scroll") + "\n" + marked
            marked = WAVE_CAST.sub(lambda match: match.group() + match[1] + marker(
                "wave_casts", f"{frame},_root.id,io._x,io._y,{match[2]}"), marked)
            if marked != action:
                write(path.relative_to(repository), marked)

    world_symbols = set()
    for linkage in ("fly5", "diamond", "diamond2"):
        symbol = links[linkage]
        folder = next(repository.glob(f"DefineSprite_{symbol}_*"))
        for path in folder.rglob("*.as"):
            action = path.read_text(encoding="utf-8")
            marked = CAST.sub(lambda match: match.group() + match[1] + marker(
                "world_shots", f"{symbol},this.getDepth(),_currentframe,_root.id,initObject._x,initObject._y,"
                f"initObject._rotation,{match[2]}"), action)
            if linkage == "diamond2" and diamond_pickup_diagnostic and path.parent.name == "frame_1":
                marked = instrument_diamond(marked)
            if linkage == "fly5" and (fighter_seeds is not None or diamond_pickup_diagnostic):
                if path.name == "DoAction.as":
                    roll = "_X = random(201) + 50;"
                    source_draw = roll + "\nvar originalFighterX = _X;"
                    if fighter_seeds is not None:
                        source_draw = roll + """
var originalFighterX = _X;
if(_root.__hq.mode == 2 && _root.__hq.fighterSeeds.length > 0)
   _X = _root.__hq.fighterSeeds.shift();"""
                    marked = marked.replace(roll, source_draw)
                    marked = marked.replace("sc = 25;", "sc = 25;\n" + marker(
                        "fighter_births", "this.getDepth(),originalFighterX,_X,_Y,fly.fly.fly._rotation,fly.leave")
                        + "\n" + marker("fighter_sequence", "this.getDepth(),1,_currentframe"))
                    marked = CAST.sub(lambda match: match.group() + match[1] + marker(
                        "fighter_sequence", "this.getDepth(),5,_currentframe"), marked)
                if fighter_seeds is not None and path.relative_to(repository) == FIGHTER_MOVER:
                    marked = marked.replace("      _parent.speed *= 1.05;", """      var oldRotation = _parent.fly.fly.fly._rotation;
      _parent.speed *= 1.05;""")
                    move = "      if(_parent.fly.hitTest(_root.tborder)"
                    fields = ("_parent.getDepth(),_parent._currentframe,_parent._x,_parent._y,_parent.fly._x,"
                              "_parent.fly._y,_parent.xp,_parent.yp,oldRotation,_parent.speed,"
                              "bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax")
                    marked = marked.replace(move, "      var bounds = _parent.fly.getBounds(_root);\n      "
                                            + marker("fighter_moves", fields) + "\n      "
                                            + marker("fighter_sequence", "_parent.getDepth(),2,_parent._currentframe")
                                            + "\n" + move)
                    border = "         _parent.gotoAndStop(8);"
                    side = ("_parent.fly.hitTest(_root.tborder) ? 0 : _parent.fly.hitTest(_root.rborder) ? 1 : "
                            "_parent.fly.hitTest(_root.bborder) ? 2 : 3")
                    fields = (f"_parent.getDepth(),_parent._currentframe,({side}),"
                              "bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax")
                    marked = marked.replace(border, "         " + marker("fighter_borders", fields) + "\n         "
                                            + marker("fighter_sequence", "_parent.getDepth(),3,_parent._currentframe")
                                            + "\n" + border)
                    turn = "      _parent.fly.fly.fly._rotation += turning;"
                    fields = ("_parent.getDepth(),_parent._currentframe,targetTheta,_parent.fly.fly.fly._rotation,"
                              "turning,_parent.fly.leave")
                    marked = marked.replace(turn, turn + "\n      " + marker("fighter_turns", fields) + "\n      "
                                            + marker("fighter_sequence", "_parent.getDepth(),4,_parent._currentframe"))
            if marked != action:
                world_symbols.add(symbol)
                write(path.relative_to(repository), marked)

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent],
                   check=True)
    header, tags = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), patched in zip(original_tags, tags) if (frame, tag, data) != patched]
    expected = {12, 133, 973, 985, 986, 990, 991, 993, 994, 1006, 1658, 1709, 1710, 1712} | world_symbols
    if tank_diagnostic:
        expected.add(1005)
    if diamond_pickup_diagnostic:
        expected.update((221, 222, 223, 224, 231, 232, 295, 296, 589, 650, 873, 874))
    if (header != original_header or len(original_tags) != len(tags) or len(changes) != len(expected) + 1
            or {change for change in changes if change[1] != 39} != {(369, 12, None)}
            or {symbol for _, tag, symbol in changes if tag == 39} != expected):
        raise ValueError(f"Unexpected tag changes in temporary source: {changes}")
    return changes


def capture(browser, origin, early_lethal, mission, tank_diagnostic, fighter_seeds):
    page = browser.new_page(viewport={"width": 600, "height": 700})
    try:
        page.route("**/*", lambda route: route.continue_()
                   if route.request.url.startswith(origin + "/") else route.abort())
        page.goto(origin)
        page.evaluate("window.loadPromise")
        page.wait_for_timeout(900)
        page.mouse.click(300, 590)
        page.wait_for_timeout(10300)
        base.tap_key(page, "Enter")
        page.wait_for_function("window.hq.status.some(row => row[0] === 369 && row[1] === 1)", timeout=21000)
        base.tap_key(page, "2" if early_lethal else "1")
        base.wait_for_state(page, "row[0] === 0", timeout=8000)
        first = page.evaluate("window.stageTrace[0]")
        if first[1] != 182 or first[3] != -494.95 or first[5] != -16357 or first[7] != 0:
            raise ValueError(f"Raiden HQ backdrop or native clock did not initialize: {first}")
        if tank_diagnostic or fighter_seeds is not None:
            end_tick = 356 if tank_diagnostic else 140
            base.wait_for_state(page, "row[0] >= arg", arg=end_tick, timeout=25000)
            return page.evaluate("({trace: window.stageTrace, ...window.hq})")
        base.wait_for_state(page, "row[10] === 228", timeout=145000)
        base.tap_key(page, "ArrowRight")
        page.wait_for_timeout(160)
        base.tap_key(page, "Enter")
        base.wait_for_state(page, "row[16] === 393 && row[28] >= 2", timeout=10000)
        if mission:
            base.wait_for_state(page, "row[16] === 393 && row[28] === 1428", timeout=85000)
            for _ in range(4):
                base.tap_key(page, "ArrowDown")
                page.wait_for_timeout(140)
            page.keyboard.down("Enter")
            try:
                page.wait_for_timeout(400)
                last = page.evaluate("window.stageTrace.at(-1)")
                if (last[16], last[27], last[30]) != (393, 1, 7):
                    raise ValueError(f"Native ending did not hold before releasing Enter: {last}")
            finally:
                page.keyboard.up("Enter")
            base.wait_for_state(page, "row[16] === 369 && row[27] === 2", timeout=10000)
        return page.evaluate("({trace: window.stageTrace, ...window.hq})")
    except base.PlaywrightTimeout:
        print("Latest Raiden HQ samples:", page.evaluate("window.stageTrace.slice(-3)"), flush=True)
        print("Raiden HQ states:", page.evaluate("window.hq.status.slice(-6)"), flush=True)
        print("Raiden HQ boundaries:", page.evaluate(
            "({hp: window.hq.hp, awards: window.hq.awards, flow: window.hq.flow.slice(-9)})"), flush=True)
        raise
    finally:
        page.close()


def validate(observations, early_lethal, mission, tank_diagnostic, fighter_seeds, diamond_pickup_diagnostic,
             collect_pickups):
    rows = observations["trace"]
    if [row[0] for row in rows] != list(range(len(rows))):
        raise ValueError("Nonconsecutive root samples")
    if fighter_seeds is not None:
        if [row[3] for row in observations["fighter_births"]] != fighter_seeds or not observations["fighter_borders"]:
            raise ValueError(f"Missing fighter birth or border callback: "
                             f"{observations['fighter_births']}, {observations['fighter_borders']}")
        return
    if tank_diagnostic:
        if not observations["tank_detectors"] or len(observations["tank_defeats"]) != 2:
            raise ValueError("Missing support-tank turret callbacks or one of the defeat awards")
    elif not set(range(182, 192)) <= {row[1] for row in rows} or not any(row[16] == 393 for row in rows):
        raise ValueError("Missing natural stage or ending handoff")
    if any({row[1] for row in observations[group]} != set(BOSSES) for group in ("actors", "detectors", "awards")):
        raise ValueError("Missing a live boss form")
    if len(observations["awards"]) != 3:
        raise ValueError("Missing defeat award")
    families = {row[-2] for row in observations["casts"]}
    if not {"shot", "shot6", "boss8b", "boss8c", "boss8bdead", "boss8dead", "1up", "pdebris", "combo"} <= families:
        raise ValueError(f"Missing original attacks or handoffs: {families}")
    if early_lethal:
        if not any(row[1] == 986 and row[8] == 0 and row[11] == 0 and rows[row[0]][2] == 1
                   for row in observations["actors"]):
            raise ValueError("Missing original first-form scroll gate")
    elif ("shot7" not in families or len(observations["crystal_emitter"]) < 20
          or sum(row[1] == 994 and row[17] == 0 for row in observations["actors"]) < 2):
        raise ValueError("Missing core spinning cycles or their crystal emitter")
    if mission and (rows[-1][16] != 369 or rows[-1][27] != 2 or not any(row[30] == 7 for row in rows)):
        raise ValueError("Missing native ending Continue and mission restart")
    if diamond_pickup_diagnostic:
        labels = {row[1] for row in observations["pickup_labels"]}
        guns = {row[2] for row in observations["pickup_loads"] if row[1] == 296}
        if (len(observations["fighter_births"]) != 3 or len(observations["diamond_births"]) != 7
                or not observations["diamond_rolls"] or not observations["stage_diamond_draws"]
                or not observations["shot_pool"] or len(guns) != 3 or labels != guns
                or not any(row[1] == 874 for row in observations["pickup_loads"])):
            raise ValueError(f"Incomplete diamond and pickup diagnostic: "
                             f"births {observations['diamond_births']}, pickups {observations['pickup_loads']}, "
                             f"labels {observations['pickup_labels']}")
        if collect_pickups and (
                len(observations["pickup_contacts"]) < 4 or len(observations["pickup_credit"]) != 1):
            raise ValueError(f"Missing demonstrated pickup contacts: {observations['pickup_contacts']}")
        pool_column = FIELDS.index("shot_pool")
        for tick, events in groupby(observations["shot_pool"], key=lambda row: row[0]):
            pool = [(event[13], event[14]) for event in events if event[13] is not None and event[14] is not None]
            if not pool:
                continue
            current = rows[tick][pool_column]
            following = rows[tick + 1][pool_column] if tick + 1 < len(rows) else None
            if ((current is not None and pool[0][0] != current)
                    or (following is not None and pool[-1][1] != following)
                    or any(before[1] != after[0] for before, after in zip(pool, pool[1:]))):
                raise ValueError(f"Shot pool callback order does not reconcile at raw tick {tick}: {pool}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--early-lethal", action="store_true")
    destination = parser.add_mutually_exclusive_group()
    destination.add_argument("--mission", action="store_true", help="Follow the original ending through mission 2")
    destination.add_argument("--tank-diagnostic", action="store_true",
                             help="Use the early lethal route and record support-tank turret and defeat callbacks")
    destination.add_argument("--fighter-diagnostic", type=int, nargs=3, metavar="X",
                             help="Override three fighter spawn X draws and record their opening callbacks")
    destination.add_argument("--diamond-pickup-diagnostic", action="store_true",
                             help="Record the main route's diamond RNG, pickups, and projectile pool callbacks")
    parser.add_argument("--collect-pickups", action="store_true",
                        help="For the diamond and pickup diagnostic, move only the pickup collector to each item")
    parser.add_argument("--fighter-ship-x", type=int, default=277,
                        help="Use this protected ship X when recording the fighter diagnostic")
    parser.add_argument("--scratch-root", type=Path, default=Path("D:/RaidenX-reference"))
    parser.add_argument("--output", type=Path, default=base.ROOT / "reverse_engineering/reference/stage8-boss")
    args = parser.parse_args()
    if args.collect_pickups and not args.diamond_pickup_diagnostic:
        parser.error("--collect-pickups requires --diamond-pickup-diagnostic")
    early_lethal = (args.early_lethal or args.tank_diagnostic) and not args.diamond_pickup_diagnostic
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    original_header, original_tags = base.root_tags(args.swf)
    links = linkage_ids(original_tags)
    version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    args.scratch_root.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="raidenx-stage8-", dir=args.scratch_root) as directory:
        scratch = Path(directory)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch,
                             original_header, original_tags, links, args.tank_diagnostic, args.fighter_diagnostic,
                             args.fighter_ship_x, args.diamond_pickup_diagnostic, args.collect_pickups)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    observations = capture(browser, f"http://127.0.0.1:{server.server_port}", early_lethal,
                                           args.mission, args.tank_diagnostic, args.fighter_diagnostic)
                    browser_version = browser.version
            finally:
                server.shutdown()
                worker.join()
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed during capture")
    observations.pop("status")
    validate(observations, early_lethal, args.mission, args.tank_diagnostic, args.fighter_diagnostic,
             args.diamond_pickup_diagnostic, args.collect_pickups)
    observations["casts"] = [row[:4] + [links[row[8]]] + row[4:] for row in observations["casts"]]
    observations["wave_casts"] = [row[:2] + [links[row[5]]] + row[2:] for row in observations["wave_casts"]]
    observations["world_shots"] = [row + [links[row[-1]]] for row in observations["world_shots"]]
    seed = {"wave": 182, "wave_clock": 0, "background_y": -494.95,
            "ship_x": 277, "ship_y": 337, "ship_hitbox_x": -10000}
    fixture = {"source_sha256": digest, "ruffle": version, "browser": browser_version, "root_tag_changes": changes,
               "seek": seed, "fields": FIELDS, **{f"{key}_fields": fields for key, fields in GROUP_FIELDS.items()},
               **observations}
    args.output.mkdir(parents=True, exist_ok=True)
    prefix = "early-lethal-" if early_lethal else ""
    filename = ("tank-diagnostic-trace.json" if args.tank_diagnostic else
                prefix + ("mission-trace.json" if args.mission else "trace.json"))
    if args.fighter_diagnostic is not None:
        seed["fighter_x"] = args.fighter_diagnostic
        seed["ship_x"] = args.fighter_ship_x
        ship_suffix = "" if args.fighter_ship_x == 277 else f"-ship-{args.fighter_ship_x}"
        filename = "fighter-" + "-".join(map(str, args.fighter_diagnostic)) + ship_suffix + "-trace.json"
    if args.diamond_pickup_diagnostic:
        filename = "diamond-pickup-contacts-trace.json" if args.collect_pickups else "diamond-pickup-trace.json"
    (args.output / filename).write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(observations['trace'])} ticks, {len(observations['casts'])} boss attachments, "
          f"{len(observations['tank_shots'])} tank shots and {len(observations['crystals'])} crystals.")


if __name__ == "__main__":
    main()
