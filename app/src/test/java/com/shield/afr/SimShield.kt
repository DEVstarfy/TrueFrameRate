package com.shield.afr

/** A simulated Shield with a virtual clock, so hours of viewing run in seconds. */
import com.shield.afr.core.*; import com.shield.afr.data.*
import kotlin.coroutines.*; import kotlin.random.Random
internal const val PV="com.amazon.amazonvideo.livingroom"
internal data class Clip(val at:Double,val title:String,val st:Int,val fps:Double,val present:Boolean=true,val layer:Int=1,val fg:String=PV)
internal class SimShield(val segs0:List<Clip>,val cmd:Double=0.06,val seed:Int=1,val late:Double=0.0,val rough:Boolean=false,val latOK:Boolean=true,val drops:Boolean=true,val killDirect:Boolean=false,val load:Double=5.0,val loadAbsent:Boolean=true,val verbose:Boolean=false,val blank:Double=0.0):EngineHost{
 val hz=mapOf(102 to 29.97003,103 to 23.976025,110 to 25.0,108 to 50.0,111 to 24.000002,109 to 60.000004,120 to 59.94006,119 to 30.000002)
 val segs=segs0.toMutableList();val r=Random(seed);var t=0.0;var req=120;var mode=120;var modeAt=-1.0
 val sw=ArrayList<Pair<Double,Int>>();val badges=ArrayList<Pair<Double,BadgeEvent>>();val keys=ArrayList<Pair<Double,Int>>();val logs=ArrayList<String>();var cmds=0;val mem=HashMap<String,FpsFamily>()
 val history=ArrayList<Triple<Double,Double,Double>>() 
 fun p(s:String){logs.add(String.format("%7.2f %s",t,s));if(verbose)println(logs.last())}
 var lastV=0.0;var lf=-1L;var ls:Clip?=null;val ring=ArrayDeque<Double>();var tot=0;var dr=0;var s0=0.0;var s1=0.0
 fun seg(x:Double=t)=segs.lastOrNull{it.at<=x}
 private fun adv(){ if(mode!=req&&t>=modeAt){run(modeAt);mode=req};run(t)}
 private fun run(to:Double){while(true){val v=lastV+1/hz[mode]!!;if(v>to)break;lastV=v;val s=seg(v)
  if(s!==ls){if(ls?.layer!=s?.layer){ring.clear();tot=0;dr=0};ls=s;lf=-1}
  if(s!=null&&s.present&&s.st==3&&s.fps>0){var f=((v-s.at)*s.fps).toLong();if((rough&&v-s.at<0.6&&r.nextDouble()<0.3)||r.nextDouble()<late)f=lf
   if(f>lf){if(lf>=0&&drops)dr+=(f-lf-1).toInt().coerceAtLeast(0);lf=f;ring.addLast(v);if(ring.size>127)ring.removeFirst();if(tot==0)s0=v;tot++;s1=v}}}}
 override fun nowMs()=((t+1000)*1000).toLong()
 override suspend fun sleep(ms:Long){t+=ms/1000.0;adv()}
 private fun set(id:Int,why:String){adv();if(req!=id){req=id;modeAt=t+0.25;sw.add(t to id);p("MODE ${hz[id]} [$why]")
   if(killDirect){val s=seg();if(s!=null&&s.present&&s.st==3){segs.removeAll{it.at>t};segs.add(Clip(t+0.3,"",0,0.0,false));p("PLAYER DIED")}}}}
 override fun applyMode(modeId:Int,reason:String):Boolean{set(modeId,reason);return true}
 override fun restoreBase(reason:String)=set(120,"base: $reason")
 override fun badge(event:BadgeEvent){badges.add(t to event);p("BADGE $event")}
 override fun log(level:LogLevel,message:String)=p("$level $message")
 override fun recall(key:String)=mem[key];override fun remember(key:String,family:FpsFamily){mem[key]=family;p("REMEMBER $key ${family.label}")}
 var back:Clip?=null
 override suspend fun shell(command:String):String?{cmds++;t+=cmd*(0.7+0.6*r.nextDouble());adv();val c=command;val s=seg();val pl=s!=null&&s.present
  return when{
   c.startsWith("dumpsys display")->"modeId 120, defaultModeId 120\n mActiveModeId=$mode\n"+hz.entries.joinToString("\n"){"{id=${it.key}, width=3840, height=2160, fps=${it.value}}"}
   c.startsWith("dumpsys media_session")->"  Sessions Stack - have 1 sessions:\n"+(if(pl)"    tag $PV/tag (userId=0)\n      package=$PV\n      active=true\n      state=PlaybackState {state=${s!!.st}, position=${((t-s.at)*1000).toLong()}, buffered position=0, speed=1.0, updated=1, actions=1}\n      metadata: size=3, description=${s.title}, null, null\n" else "")+"Audio playback\n"
   c.startsWith("dumpsys activity")->"    mResumedActivity: ActivityRecord{e7 u0 ${s?.fg?:PV}/${s?.fg?:PV}.${if(pl)"player.PlayerActivity" else "MainActivity"} t1}"
   c.contains("--list")->if(pl)"Other#0\nSurfaceView - $PV/x#${s!!.layer}" else "Other#0"
   c.contains("--latency")->{val per=(1e9/hz[mode]!!).toLong();"$per\n"+(if(latOK&&pl)ring.joinToString("\n"){val n=((it+1000)*1e9).toLong();"$n $n $n"} else "")}
   c.contains("-clear")->{tot=0;dr=0;""}
   c.contains("-dump")->if(ls==null)"" else "layerName = SurfaceView - $PV/x#${ls!!.layer}\ntotalFrames = $tot\ndroppedFrames = $dr\naverageFPS = ${if(tot>1)(tot-1)/(s1-s0) else 0.0}\n"
   c.startsWith("input keyevent")->{val k=c.split(" ")[2].toInt();keys.add(t to k);p("KEY $k");when(k){
     4->if(pl){back=s;segs.removeAll{it.at>t};segs.add(Clip(t,"",0,0.0,false))}
     23->if(!pl&&back!=null){segs.add(Clip(t,back!!.title,6,0.0,!loadAbsent,2));segs.add(Clip(t+load,back!!.title,3,back!!.fps,true,2))}
     127->if(pl&&s!!.st==3){back=s;val rest=segs.filter{it.at>t};segs.removeAll{it.at>t};segs.add(Clip(t,s.title,2,0.0,true,s.layer));segs.addAll(rest)}
     126->if(pl&&s!!.st==2&&back!=null){val rest=segs.filter{it.at>t};segs.removeAll{it.at>t};segs.add(Clip(t,back!!.title,3,back!!.fps,true,s.layer));segs.addAll(rest)}};""}
   else->""}}
 fun run(sec:Double,set:EngineSettings):RateEngine{val e=RateEngine(this);var err:Throwable?=null
  val b:suspend ()->Unit={while(t<sec){val w=e.tick(set);val from=t;t+=w/1000.0;adv();history.add(Triple(from,t,hz[mode]!!))}}
  b.startCoroutine(Continuation(EmptyCoroutineContext){it.exceptionOrNull()?.let{x->err=x}});err?.let{throw it};return e}}
internal fun rule(sm:SwitchMode=SwitchMode.DIRECT,fixed:Double?=null,p60:Double?=59.94)=mapOf(PV to AppRule(PV,"Prime Video",true,switchMode=sm,fixedModeFps=fixed,pref60=p60))
