// Development-only replacement for root frame 369 in a temporary SWF copy.
levelno = 1;
stop();

if(_root.__referenceWeaponProbe == undefined)
{
   var probe = _root.createEmptyMovieClip("__referenceWeaponProbe",1048000);
   // Linkage and primary and secondary inventory before contact. The item chooses its color.
   probe.cases = [["gup",1,0,0,0,0],["gup",3,0,0,0,0],
      ["gup",0,4,0,0,0],["gup",8,0,0,0,0],
      ["mup",1,0,0,0,0],["mup",0,0,5,0,2],
      ["mup",0,0,5,0,3],["mup",0,0,5,4,0],
      ["bup",1,0,0,0,0],["pup",1,0,0,1,0]];
   probe.fixture = -1;
   probe.wait = 0;
   probe.onEnterFrame = function()
   {
      var game = _root;
      if(game._currentframe != 369)
      {
         return;
      }
      if(this.fixture < 0)
      {
         if(game.ctrl != 1 || !Key.isDown(71))
         {
            return;
         }
         this.fixture = 0;
      }
      if(this.fixture >= this.cases.length)
      {
         return;
      }
      if(this.wait > 0)
      {
         this.wait--;
         if(this.wait == 5)
         {
            this.item._x = game.plane._x;
            this.item._y = game.plane._y;
         }
         if(this.wait == 0)
         {
            trace("RAIDENX_PROBE," + this.fixture + "," + game.gvc + "," + game.gls + "," + game.gps + "," + game.mnc + "," + game.mhm + "," + game.bbno + "," + game.itemno + "," + game.score);
            if(this.item != undefined)
            {
               this.item.removeMovieClip();
            }
            this.fixture++;
         }
         return;
      }
      var fixture = this.cases[this.fixture];
      game.gvc = fixture[1];
      game.gls = fixture[2];
      game.gps = fixture[3];
      game.mnc = fixture[4];
      game.mhm = fixture[5];
      game.score = 0;
      game.itemno = 0;
      game.bbno = 3;
      this.item = game.itemc.attachMovie(fixture[0],"__referenceWeaponItem",9000,{_x:40,_y:80});
      this.item.gotoAndStop(2);
      this.wait = 7;
   };
}
