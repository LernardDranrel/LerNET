// Only the in-memory rehearsal owns this state. Effects are timers that return tagged events.
const sessionDemo=(()=>{
  function initial(phase,mode,profile,serial=0){
    return {phase,owner:phase==="off"?null:mode,profile,serial,next:null,probeResult:["timeout","holding"].includes(phase)?phase:"online"};
  }
  function reduce(session,event) {
    if(event.serial!==undefined && event.serial!==session.serial)return null;
    const effect=(phase,next,delay,patch={})=>{
      const state={...session,...patch,phase,serial:session.serial+1};
      return {state,effect:next?{type:next,serial:state.serial,delay}:null};
    };
    switch(event.type){
      case "start":
        if(session.phase!=="off")return null;
        return effect("starting","started",600,{owner:event.mode,profile:event.profile,probeResult:event.outcome||"online"});
      case "started":
        if(session.phase!=="starting")return null;
        return effect("checking","checked",950);
      case "check":
        if(!["online","timeout","holding"].includes(session.phase))return null;
        return effect("checking","checked",740);
      case "checked":
        if(session.phase!=="checking")return null;
        return effect(session.probeResult,null,0);
      case "stop":
        if(["off","stopping"].includes(session.phase))return null;
        return effect("stopping","stopped",560,{next:event.next||null});
      case "stopped":
        if(session.phase!=="stopping")return null;
        if(session.next)return effect("starting","started",600,{owner:session.next.mode,profile:session.next.profile,next:null,probeResult:"online"});
        return effect("off",null,0,{owner:null,next:null});
      default:
        return null;
    }
  }
  function controller(fixture,onState){
    let active=fixture,handle;
    function dispatch(event) {
      const result=reduce(active,event);
      if(!result)return false;
      clearTimeout(handle);active=result.state;
      onState(active,event.type);
      if(result.effect)handle=setTimeout(()=>dispatch(result.effect),result.effect.delay);
      return true;
    }
    return {
      dispatch,
      get state(){return active;},
      reset(phase,mode,profile){clearTimeout(handle);active=initial(phase,mode,profile,active.serial+1);}
    };
  }
  return {initial,reduce,controller};
})();
