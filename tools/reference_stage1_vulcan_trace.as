// Trace-only additions to the original sprite 1485 Frame 1 script.
if(Key.isDown(_root.shtopt) && _root.shoot == 1 && _root.pause == 0)
{
   var observer = _root.__combatObserver;
   if(observer != undefined)
   {
      observer.emit(4, 0, [_root.v1.vc._currentframe, _root.v2.vc._currentframe, _root.v3.vc._currentframe]);
   }
   if(_root.v1.vc._currentframe == 1)
   {
      if(observer != undefined) observer.emit(4, 1, []);
      _root.v1.gotoAndStop(1);
      _root.v1.vc.play();
      gotoAndPlay(3);
   }
   else if(_root.v2.vc._currentframe == 1)
   {
      if(observer != undefined) observer.emit(4, 2, []);
      _root.v2.gotoAndStop(1);
      _root.v2.vc.play();
      gotoAndPlay(3);
   }
   else if(_root.v3.vc._currentframe == 1)
   {
      if(observer != undefined) observer.emit(4, 3, []);
      _root.v3.gotoAndStop(1);
      _root.v3.vc.play();
      gotoAndPlay(3);
   }
}
