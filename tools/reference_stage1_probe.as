// Instrumented replacement for the sole root frame 369 action in r.swf.
// The original two lines stay first. This script is used in a temporary copy.
levelno = 1;
stop();

if(_root.__referenceProbe == undefined)
{
   var probe = _root.createEmptyMovieClip("__referenceProbe", 1048000);
   probe.elapsedTicks = _root.referenceProbeTicks == undefined ? 0 : _root.referenceProbeTicks;
   probe.seekStage2 = false;
   probe.seekStage3 = false;
   probe.seekLaterStages = false;
   probe.seekFactoryClear = false;
   probe.seekFinalStages = false;
   probe.seekFinalOpenings = false;
   probe.seekCode = _root.referenceProbeSeekCode == undefined ? 0 : _root.referenceProbeSeekCode;
   probe.onEnterFrame = function()
   {
      var game = _root;
      if(this.seekStage2 && game._currentframe == 369 && Key.isDown(119))
      {
         // Development-only shortcut to the original stage-clear sequence.
         this.seekStage2 = false;
         game.back._y = 0;
         game.lv1.gotoAndStop(115);
      }
      if(this.seekStage3 && game._currentframe == 372 && Key.isDown(119))
      {
         this.seekStage3 = false;
         game.back._y = 0;
         game.lv1.gotoAndStop(134);
      }
      if(this.seekLaterStages && Key.isDown(119))
      {
         if(game._currentframe == 375 && this.seekCode < 1)
         {
            this.seekCode = 1;
            game.back._y = 0;
            game.lv1.gotoAndStop(153);
         }
         else if(game._currentframe == 378 && this.seekCode < 2)
         {
            this.seekCode = 2;
            game.back._y = 0;
            game.lv1.gotoAndStop(122);
         }
      }
      if(this.seekFinalStages)
      {
         if(game._currentframe == 369 && this.seekCode < 10 && Key.isDown(72))
         {
            this.seekCode = 10;
            game.gotoAndStop("lev6");
         }
         if(game._currentframe == 384 && this.seekCode == 10 && Key.isDown(66))
         {
            this.seekCode = 11;
            // Match the results gate after the skipped Asteroid Belt warp.
            game.back._y = 0;
            game.lv1.gotoAndStop(199);
         }
         if(game._currentframe == 387)
         {
            if(this.seekCode == 11 && Key.isDown(86))
            {
               this.seekCode = 12;
               game.back._y = -1.85;
               game.lv1.gotoAndStop(90);
            }
            if(this.seekCode == 12 && Key.isDown(67) && game.lv1.grn.boss.fly.hp > 0)
            {
               this.seekCode = 13;
               game.lv1.grn.boss.fly.hp = 0;
            }
            if((this.seekCode == 13 && (game.lv1.grn.boss.gone == 1 || game.lv1.grn.boss == undefined)
                || this.seekFinalOpenings && this.seekCode == 11) && Key.isDown(71))
            {
               if(this.seekFinalOpenings)
               {
                  game.back._y = 0;
               }
               this.seekCode = 14;
               game.lv1.gotoAndStop(95);
            }
         }
         if(game._currentframe == 390)
         {
            if(this.seekCode >= 13 && this.seekCode < 15 && Key.isDown(86))
            {
               this.seekCode = 15;
               game.back._y = -494.95;
               game.lv1.gotoAndStop(182);
            }
            if(this.seekCode == 15 && Key.isDown(74) && game.scroll == 0 && game.lv1.grn.boss8.fly.hp > 0)
            {
               this.seekCode = 16;
               game.lv1.grn.boss8.fly.hp = 0;
            }
            if(this.seekCode == 16 && Key.isDown(75) && game.lv1.grn.boss8b.fly.hp > 0)
            {
               this.seekCode = 17;
               game.lv1.grn.boss8b.fly.hp = 0;
            }
            if(this.seekCode == 17 && Key.isDown(76) && game.lv1.grn.boss8c.fly.hp > 0)
            {
               this.seekCode = 18;
               game.lv1.grn.boss8c.fly.hp = 0;
            }
            if(this.seekCode == 18 && Key.isDown(78) && game.lv1.bossdead == 1)
            {
               this.seekCode = 19;
               game.lv1.gotoAndStop(191);
            }
         }
      }
      if(this.seekLaterStages && game._currentframe == 381)
      {
         if(this.seekCode == 2 && this.factoryOriginChecked != 1)
         {
            this.factoryOriginChecked = 1;
            if(game.back._y > -6000)
            {
               // A sought Stage 4 clear can leave its modified transform on this depth in Ruffle.
               game.back._y = -6014.45;
               this.factoryOriginReset = 1;
            }
         }
         if(this.seekCode < 3 && Key.isDown(120))
         {
            this.seekCode = 3;
            // Frame 200 follows 5575 uninterrupted wave-clock ticks.
            game.back._y = -1276.55;
            game.lv1.gotoAndStop(200);
         }
         if(this.seekCode == 3 && Key.isDown(121))
         {
            this.seekCode = 4;
            // Snapshot the corresponding authored interior frame at the scroll threshold.
            game.back._y = -200;
            game.level5back.bground.gotoAndStop(2);
         }
         if(this.seekCode == 4 && Key.isDown(74) && game.lv1.grn.boss5a.fly.hp > 0)
         {
            this.seekCode = 5;
            game.lv1.grn.boss5a.fly.hp = 0;
         }
         if(this.seekCode == 5 && Key.isDown(75) && game.lv1.sky.boss5b.fly.hp > 0)
         {
            this.seekCode = 6;
            game.lv1.sky.boss5b.fly.hp = 0;
         }
         if(this.seekCode == 6 && Key.isDown(76) && game.lv1.air.boss5c.fly.hp > 0)
         {
            this.seekCode = 7;
            game.lv1.air.boss5c.fly.hp = 0;
         }
         if(this.seekCode == 7 && Key.isDown(77) && game.lv1._currentframe == 201
            && game.lv1.bossdead == 1 && game.back._y > 350)
         {
            this.seekCode = 8;
            // Run the original callback if this Ruffle version stays on backdrop frame 2.
            game.back.gotoAndStop(4);
         }
         if((this.seekCode == 8 && game.lv1._currentframe == 201
             || this.seekFactoryClear && this.seekCode == 2) && Key.isDown(78))
         {
            this.seekCode = 9;
            // Preserve the original results and Continue actions when seeking past factory combat.
            game.back._y = 351;
            game.lv1.gotoAndStop(204);
         }
      }
      var controls = Key.isDown(37) + 2 * Key.isDown(39)
         + 4 * Key.isDown(38) + 8 * Key.isDown(40)
         + 16 * Key.isDown(game.shtopt) + 32 * Key.isDown(game.bbopt);
      var volleySlots = game.v1.vc._currentframe + "," + game.v2.vc._currentframe
         + "," + game.v3.vc._currentframe;
      var firstFly = game.lv1.enemy1;
      var boss5a = game.lv1.grn.boss5a;
      var boss5b = game.lv1.sky.boss5b;
      var boss5c = game.lv1.air.boss5c;
      var endingMenu;
      if(game._currentframe == 393 && game.manim._currentframe == 1428)
      {
         endingMenu = game.manim.getInstanceAtDepth(-15110);
         if(endingMenu == undefined)
         {
            for(var childName in game.manim)
            {
               var candidate = game.manim[childName];
               if(typeof candidate == "movieclip" && candidate._totalframes == 8 && candidate.confirm != undefined)
               {
                  endingMenu = candidate;
               }
            }
         }
      }
      var state = [this.elapsedTicks, game._currentframe, game.lv1._currentframe,
         game.lv1.launcher._currentframe, game.ctrl, game.pause, game.plane._x,
         game.plane._y, game.back._y, game.bbno, game.score, game.credit, game.id,
         controls, volleySlots, firstFly._x, firstFly._y, firstFly.xp, firstFly.yp,
         firstFly.fly._currentframe, firstFly.gone, game.levelno, game.el.ebonus._currentframe,
         game.dif, game.back._currentframe, game.level5back.bground._currentframe,
         game.lv5anim._currentframe, boss5a._currentframe, boss5b._currentframe,
         boss5c._currentframe, boss5a._y, boss5b._y, boss5c._y, boss5a.fly.hp,
         boss5b.fly.hp, boss5c.fly.hp, game.lv1.bossdead, game.sctrl3.bgMusic.position,
         game.sctrl3.bgMusic.duration, game.scroll, game.galaxybg._currentframe, this.seekCode,
         this.factoryOriginReset, game.missionno, game.manim._currentframe, game.manim.bonusadded,
         endingMenu._currentframe, game.sctrl.bgMusic.position, game.sctrl.bgMusic.duration,
         game.lv1.grn.boss.fly.hp, game.lv1.grn.boss._y, game.lv1.grn.boss.gone,
         game.lv1.grn.boss8.fly.hp, game.lv1.grn.boss8b.fly.hp, game.lv1.grn.boss8c.fly.hp,
         game.lv1.p1dead, game.gvc, game.gls, game.gps, game.mnc, game.mhm, game.busedno, game.itemno];
      trace("RAIDENX_PROBE," + state.join(","));
      this.elapsedTicks++;
      _root.referenceProbeTicks = this.elapsedTicks;
      _root.referenceProbeSeekCode = this.seekCode;
   };
}
