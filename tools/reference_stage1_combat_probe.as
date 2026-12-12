// Appended observer for the original root frame 369 action in a temporary SWF.
levelno = 1;
stop();
var observer = _root.createEmptyMovieClip("__combatObserver", 1048000);
observer.tick = 0;
observer.actors = {};
observer.emit = function(kind, index, values)
{
   trace("RAIDENX_PROBE," + [kind, this.tick, index].concat(values).join(","));
};
observer.onEnterFrame = function()
{
   var g = _root;
   if(g._currentframe != 369) return;
   var mask = Key.isDown(37) + 2 * Key.isDown(39) + 4 * Key.isDown(38)
      + 8 * Key.isDown(40) + 16 * Key.isDown(g.shtopt) + 32 * Key.isDown(g.bbopt);
   var shipBounds = g.plane.ha.getBounds(g);
   var weaponController = g.plane.plane.vctrl;
   var fireController = weaponController.getInstanceAtDepth(-16383);
   if (fireController._currentframe == undefined)
   {
      fireController = weaponController.getInstanceAtDepth(1);
   }
   if (fireController._currentframe == undefined)
   {
      for (var childName in weaponController)
      {
         var child = weaponController[childName];
         if(child._totalframes == 4) fireController = child;
      }
   }
   this.emit(0, 0, [g.lv1._currentframe, mask, g.plane._x, g.plane._y,
      g.score, g.bbno, g.credit, g.plane._currentframe, g.plane.dd, g.gvc, g.pause,
      g.back._y, g.busedno, g.itemno,
      shipBounds.xMin, shipBounds.yMin, shipBounds.xMax, shipBounds.yMax,
      weaponController._currentframe, fireController._currentframe]);
   for (var property in g.lv1)
   {
      if(property.indexOf("enemy") == 0) this.actors[property] = g.lv1[property];
   }
   for (var property in this.actors)
   {
      var actor = this.actors[property];
      if(actor._currentframe == undefined)
      {
         delete this.actors[property];
         continue;
      }
      var pose = actor.fly;
      var art = pose.fly.fly;
      var bounds = art.getBounds(g);
      var body = pose.fly.getInstanceAtDepth(-16380);
      if (actor._y == -32) body = pose.fly.getInstanceAtDepth(-16377);
      if (actor._y == -16) body = pose.fly.getInstanceAtDepth(-16374);
      var box = body.getBounds(g);
      this.emit(1, Number(property.slice(5)), [actor._x, actor._y, actor.xp, actor.yp, actor._currentframe,
         pose._currentframe, pose.hp, actor.gone, art._rotation, bounds.xMin, bounds.yMin,
         bounds.xMax, bounds.yMax, box.xMin, box.yMin, box.xMax, box.yMax, actor.getDepth()]);
   }
   if (g.gvc == 1)
   {
      for (var slot = 1; slot <= 3; slot++)
      {
         var group = g["v" + slot];
         var shot = group.vc;
         var bounds = shot.getBounds(g);
         this.emit(2, slot, [shot._currentframe, group._x + shot.vc._x, group._y + shot.vc._y,
            shot.vc._currentframe, bounds.xMin, bounds.yMin, bounds.xMax, bounds.yMax]);
      }
   }
   for (var property in g.itemc)
   {
      if (property.indexOf("shot") != 0) continue;
      var enemyShot = g.itemc[property];
      var bounds = enemyShot.getBounds(g);
      if (bounds.yMax < 222 || bounds.yMin > 270) continue;
      this.emit(3, Number(property.slice(4)), [enemyShot._x, enemyShot._y,
         enemyShot._rotation, enemyShot._currentframe,
         bounds.xMin, bounds.yMin, bounds.xMax, bounds.yMax, enemyShot.hitTest(g.plane.ha)]);
   }
   this.tick++;
};
