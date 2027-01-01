-- Standalone engine simulation, not a claim about native combat delivery.
local t,logs,timers,next_timer=10,{}, {},0
local run=string.rep('a',32);local path='C:/MineCome/'..run..'/000000/'
local initial={wh_cs_playermaxopponentdistancetolock=4,wh_cs_playermaxopponentdistancetounlock=7,wh_cs_playerunlocktimeout=3,wh_rpg_LogFilepath='%USER%/Logs/',wh_rpg_LogCompression=6,wh_rpg_LogLevel=0,wh_rpg_LogType=0,wh_rpg_LogReasons=1,wh_rpg_LogInterval=10,wh_rpg_LogSize=4096,wh_rpg_TelemetryLimitedToPlayline=1,wh_rpg_LogTarget=0}
local cvars,entities,all,commands,writes={}, {}, {}, {},{}
local cvar_behavior,health_behavior,buff_behavior=nil,nil,nil
local DEATH_BUFF='44e1ccc9-9252-48a9-922d-2ae4523c69a3'
local INJURY_BUFF='a2088337-e015-4c28-8ab2-043f6925c087'
local function check(v,m)if not v then error(m,2)end end
local function npc(id,name)
 local e={id=id,this={id='wuid-'..id},hp=100,maximum=100,name=name,soul={},actor={},buff=false,injury_buff=false,prior_injury=true,health_writes=0,removes=0,adds=0,pos={x=0,y=id,z=0}}
 function e:GetName()return self.name end
 function e:GetRawId()return self.id end
 function e:GetWorldPos()return self.pos end
 function e:GetWorldBBox()return{x=-.3,y=self.pos.y-.3,z=0},{x=.3,y=self.pos.y+.3,z=1.8}end
 function e.soul:GetId()return id+1000 end
 function e.soul:GetState(key)check(key=='health','wrong health read');return e.hp end
 function e.soul:SetState(key,v)check(key=='health','wrong health write');e.health_writes=e.health_writes+1;if health_behavior then return health_behavior(e,v)end;e.hp=v end
 function e.soul:DealDamage()error('incoming must never deal native damage')end
 function e.soul:AddBuff(guid)
  check(guid==DEATH_BUFF or guid==INJURY_BUFF,'wrong buff');e.adds=e.adds+1
  if buff_behavior then return buff_behavior(e,guid)end
  if guid==DEATH_BUFF then e.buff=true;return 123 end
  e.injury_buff=true;return 124
 end
 function e.soul:HasBuffDebug(guid)
  check(guid==DEATH_BUFF or guid==INJURY_BUFF,'unexpected buff read')
  if guid==DEATH_BUFF then return e.buff end;return e.injury_buff
 end
 function e.soul:RemoveBuff(instance)
  check(instance==123 or instance==124,'foreign buff instance removed');e.removes=e.removes+1
  if instance==123 then e.buff=false else e.injury_buff=false end
 end
 function e.soul:RemoveAllBuffsByGuid()error('incoming must never remove unrelated injuries')end
 function e.soul:GetDerivedStat()error('hin is not a native derived-stat getter')end
 function e.actor:GetMaxHealth()return e.maximum end
 function e.actor:IsDead()return e.hp<=0 end
 all[id]=e;return e
end
player=npc(99,'Dude');player.pos.y=0
local a=npc(1,'unique_actor');entities={a}
System={GetCurrTime=function()return t end,LogAlways=function(line)logs[#logs+1]=line end,GetEntity=function(id)return all[id]end,GetEntityByName=function(name)for _,e in pairs(all)do if e.name==name then return e end end end,GetEntitiesInSphere=function()return entities end,GetCVar=function(name)return cvars[name]end,SetCVar=function(name,value)check(cvars[name]~=nil,'unknown cvar');writes[#writes+1]={name,value};if cvar_behavior then return cvar_behavior(name,value)end;cvars[name]=value end,ExecuteCommand=function(cmd)check(cmd=='wh_rpg_ResetLogging','unexpected command');commands[#commands+1]={cmd,path=cvars.wh_rpg_LogFilepath}end}
Script={SetTimerForFunction=function(ms,name,data)next_timer=next_timer+1;timers[next_timer]={name=name,data=data,ms=ms};return next_timer end,KillTimer=function(id)timers[id]=nil end}
Physics={RayWorldIntersection=function()return 0 end};ent_all=7
MineCome={}
dofile(MINECOME_MODULE_PATH:gsub('combat_incoming.lua$','combat_session.lua'))
dofile(MINECOME_MODULE_PATH)
local function reset()
 for k,v in pairs(initial)do cvars[k]=v end
 MineCome._gameplay_combat.active=nil;MineCome._gameplay_combat.last=nil;MineCome._gameplay_incoming.active=nil;MineCome._gameplay_incoming.last=nil
 timers={};cvar_behavior=nil;health_behavior=nil;buff_behavior=nil;t=t+5;player.hp=100;player.buff=false;player.injury_buff=false;player.prior_injury=true;all[99]=player;all[1]=a;a.name='unique_actor';entities={a};all[2]=nil
end
local function begin()
 check(MineCome.GameplayCombatBegin(run,10000,16,8),'combat begin failed')
 check(MineCome.GameplayCombatIncomingBegin(run,path),'incoming begin failed')
 check(player.buff and player.injury_buff and cvars.wh_rpg_LogType==2 and cvars.wh_rpg_LogTarget==2,'incoming not admitted')
 check(logs[#logs]:match('"bleeding_protection_original":false') and logs[#logs]:match('"bleeding_protection_active":true'),'injury guard begin readback missing')
end
local function restored()
 for k,v in pairs(initial)do check(cvars[k]==v,'cvar not restored '..k)end
 check(next(timers)==nil and not player.buff and not player.injury_buff,'timer or buff leaked')
 check(player.prior_injury,'prior injury was removed')
end
local function finish()check(MineCome.GameplayCombatEnd(run),'combat cleanup failed');restored()end
reset();player.hp=75;begin();check(player.hp==100,'native proxy not refilled')
check(MineCome.GameplayCombatSample(run,1),'sample failed')
check(logs[#logs-1]:match('"event":"identity"') and logs[#logs-1]:match('"token":1,"name":"unique_actor"') and logs[#logs]:match('"event":"sample"'),'identity not paired before sample')
local old_seen=MineCome._gameplay_incoming.active.identities[1].first_seen_ms
t=t+.1;check(MineCome.GameplayCombatSample(run,2),'second sample failed');check(MineCome._gameplay_incoming.active.identities[1].first_seen_ms==old_seen,'first seen moved')
local p=MineCome._gameplay_incoming.active;player.hp=94;local timer=p.timer;timers[timer]=nil;MineCome_GameplayIncomingTick(p.timer_data);check(player.hp==100,'real native loss not replenished')
local before=#commands;check(MineCome.GameplayCombatIncomingRotate(run,1),'rotation failed')
check(cvars.wh_rpg_LogFilepath=='C:/MineCome/'..run..'/000001/' and #commands==before+1,'rotation wrong path or reset count')
local close=logs[#logs];check(MineCome.GameplayCombatIncomingRotate(run,1) and #commands==before+1 and logs[#logs]==close,'duplicate rotation was not idempotent')
check(not MineCome.GameplayCombatIncomingRotate(run,3),'skipped epoch accepted')
finish();check(player.hp==75,'native baseline was not restored')
-- No incoming session preserves the existing outgoing behavior.
reset();check(MineCome.GameplayCombatBegin(run,10000,16,8),'outgoing begin');check(MineCome.GameplayCombatSample(run,1),'outgoing sample');finish()
-- Duplicate names and names not resolving to the exact sampled generation
-- never acquire an incoming identity.
reset();local other=npc(2,'unique_actor');entities={a,other};begin();MineCome.GameplayCombatSample(run,1)
check(logs[#logs-1]:match('"actors":%[%]'),'ambiguous names admitted');finish()
reset();other=npc(2,'unique_actor');entities={a,other}
check(MineCome.GameplayCombatBegin(run,10000,16,1),'limited combat begin');check(MineCome.GameplayCombatIncomingBegin(run,path),'limited incoming begin');MineCome.GameplayCombatSample(run,1)
check(logs[#logs-1]:match('"actors":%[%]'),'unsampled duplicate name admitted');finish()
reset();a.name='Dude';local original_named=System.GetEntityByName
System.GetEntityByName=function(name)if name=='Dude'then return player end;return original_named(name)end
begin();check(not MineCome.GameplayCombatSample(run,1),'NPC sharing player name admitted');restored();check(not MineCome._gameplay_combat.active,'ambiguous victim did not stop session');System.GetEntityByName=original_named;a.name='unique_actor'
reset();begin();MineCome.GameplayCombatSample(run,1);local stale=a;all[1]=npc(1,'unique_actor');entities={all[1]};t=t+.1
check(MineCome.GameplayCombatSample(run,2),'replacement sample');check(logs[#logs-1]:match('"token":2') and not logs[#logs-1]:match('"token":1'),'generation token reused');finish();a=stale;all[1]=a
-- Require an absent buff and every original logging value before any write.
reset();check(MineCome.GameplayCombatBegin(run,10000,16,8),'preflight combat');player.buff=true;local wc=#writes;local ac=player.adds
check(not MineCome.GameplayCombatIncomingBegin(run,path) and #writes==wc and player.adds==ac,'foreign buff mutated');player.buff=false;finish()
reset();check(MineCome.GameplayCombatBegin(run,10000,16,8),'injury preflight combat');player.injury_buff=true;wc=#writes;ac=player.adds
check(not MineCome.GameplayCombatIncomingBegin(run,path) and #writes==wc and player.adds==ac and player.injury_buff,'foreign injury guard mutated');player.injury_buff=false;finish()
reset();check(MineCome.GameplayCombatBegin(run,10000,16,8),'missing cvar combat');cvars.wh_rpg_LogCompression=nil;wc=#writes;ac=player.adds
check(not MineCome.GameplayCombatIncomingBegin(run,path) and #writes==wc and player.adds==ac,'missing baseline mutated');cvars.wh_rpg_LogCompression=6;finish()
-- A setter can throw after mutation; the attempted setting still restores.
reset();check(MineCome.GameplayCombatBegin(run,10000,16,8),'partial combat')
cvar_behavior=function(name,v)cvars[name]=v;if name=='wh_rpg_LogType' and v==2 then error('changed then threw')end end
check(not MineCome.GameplayCombatIncomingBegin(run,path),'partial setup accepted');cvar_behavior=nil;finish()
-- Injury protection failure restores only our exact guard instances, without
-- querying the unsupported intermediate-stat getter or altering prior injuries.
reset();check(MineCome.GameplayCombatBegin(run,10000,16,8),'injury setup combat')
buff_behavior=function(e,guid)if guid==DEATH_BUFF then e.buff=true;return 123 end;return false end
check(not MineCome.GameplayCombatIncomingBegin(run,path),'missing injury guard accepted');buff_behavior=nil
check(MineCome._gameplay_incoming.last.restored and logs[#logs]:match('"bleeding_protection_restored":true'),'failed injury setup cleanup unconfirmed');finish()
-- A mutating AddBuff that throws loses the returned instance: fail closed,
-- preserve that unknown instance, and never claim complete cleanup.
reset();check(MineCome.GameplayCombatBegin(run,10000,16,8),'ambiguous injury combat')
buff_behavior=function(e,guid)if guid==DEATH_BUFF then e.buff=true;return 123 end;e.injury_buff=true;error('injury added then threw')end
check(not MineCome.GameplayCombatIncomingBegin(run,path),'ambiguous injury setup accepted');buff_behavior=nil
check(player.injury_buff and not player.buff and player.prior_injury and not MineCome._gameplay_incoming.last.restored and logs[#logs]:match('"buff_restored":false'),'unknown injury instance removed or cleanup claimed complete')
-- Externally removed protection immediately ends the incoming lease. Its
-- absence is already the captured baseline, so cleanup must not remove others.
reset();begin();player.injury_buff=false
check(not MineCome.GameplayCombatSample(run,1),'lost injury guard admitted');restored()
-- Preserve foreign CVar state and block subsequent incoming admission.
reset();begin();cvars.wh_rpg_LogType=17
check(not MineCome.GameplayCombatSample(run,1),'foreign logging admitted')
check(cvars.wh_rpg_LogType==17 and not player.buff and not MineCome._gameplay_incoming.last.restored,'foreign state overwritten or cleanup claimed complete')
-- Expiry removes the guard and restores native health without a host.
reset();player.hp=88;begin();p=MineCome._gameplay_incoming.active;t=t+2.1;timer=p.timer;timers[timer]=nil;MineCome_GameplayIncomingTick(p.timer_data)
restored();check(player.hp==88 and not MineCome._gameplay_combat.active,'expiry failed')
-- Health setters that mutate then throw stop the lease, not retry upkeep.
reset();begin();p=MineCome._gameplay_incoming.active;player.hp=94
health_behavior=function(e,v)e.hp=v;error('changed then threw')end
local hw=player.health_writes;timer=p.timer;timers[timer]=nil;MineCome_GameplayIncomingTick(p.timer_data)
check(player.health_writes==hw+1 and not MineCome._gameplay_combat.active,'ambiguous upkeep retried');health_behavior=nil;restored()
-- Loss of exact player identity never changes the replacement player.
reset();begin();local original=player;player=npc(101,'Replacement');local replacement_writes=player.health_writes
check(not MineCome.GameplayCombatSample(run,1),'replacement player admitted')
check(player.health_writes==replacement_writes and original.buff and original.injury_buff and not player.injury_buff,'replacement changed or original buff blindly removed');player=original;all[101]=nil
print('Incoming native logging, identity, idempotent rotation, proxy health and cleanup simulations passed')
reset();begin();p=MineCome._gameplay_incoming.active
local movement={run=run,entity=player,id=player.id};MineCome._gameplay_movement={active=movement}
local v={x=1,y=0,z=0}
local function reaction()return MineCome.GameplayCombatIncomingAllowsReaction(run,movement,player,player.id,v)end
check(not reaction(),'normal native walking bypassed velocity guard')
player.hp=96;check(reaction(),'pending real native loss not admitted');local injured=t
local hint_count=#logs
check(logs[hint_count]:match('"event":"injury_hint","sequence":1,') and not logs[hint_count]:match('damage'),'missing timing-only injury cue')
t=t+.1;check(reaction() and p.reaction_at==injured,'repeated health read extended injury window')
timer=p.timer;timers[timer]=nil;MineCome_GameplayIncomingTick(p.timer_data)
check(player.hp==100 and reaction(),'confirmed native upkeep lost reaction allowance')
check(#logs==hint_count,'one health loss emitted more than one timing cue')
v.x=3.01;check(not reaction(),'unbounded reaction velocity');v.x=1;v.z=6.01;check(not reaction(),'vertical reaction limit relaxed');v.z=0
local correct=movement.run;movement.run=string.rep('b',32);check(not reaction(),'foreign movement run admitted');movement.run=correct
movement.stopping=true;check(not reaction(),'stopping movement admitted');movement.stopping=nil
t=injured+.501;check(not reaction(),'reaction allowance did not expire')
player.hp=95;check(reaction(),'new actual injury did not reopen window')
check(#logs==hint_count+1 and logs[#logs]:match('"event":"injury_hint","sequence":2,'),'second injury did not advance timing cue')
finish();MineCome._gameplay_movement=nil
print('Bounded native injury reaction ownership, velocity limits and nonrenewing expiry passed')
reset();begin();p=MineCome._gameplay_incoming.active
movement={run=run,entity=player,id=player.id};MineCome._gameplay_movement={active=movement};v={x=1,y=0,z=0}
check(not reaction(),'no actual injury/ACK admitted')
check(not MineCome.GameplayCombatIncomingApplied(run,0),'zero ACK opened reaction window')
check(not MineCome.GameplayCombatIncomingApplied(string.rep('b',32),1),'foreign run ACK admitted')
check(MineCome.GameplayCombatIncomingApplied(run,1) and reaction(),'new Minecraft ACK did not open reaction window')
local applied_at=p.applied_at;local ack_receipt=logs[#logs]
t=t+.751
check(not reaction(),'Minecraft reaction window did not expire')
check(MineCome.GameplayCombatIncomingApplied(run,1) and p.applied_at==applied_at and logs[#logs]==ack_receipt and not reaction(),'duplicate Minecraft ACK renewed reaction window')
check(MineCome.GameplayCombatIncomingApplied(run,3) and reaction(),'coalesced cumulative Minecraft ACK refused')
check(not MineCome.GameplayCombatIncomingApplied(run,2),'old Minecraft ACK admitted')
movement.stopping=true;check(not MineCome.GameplayCombatIncomingApplied(run,4),'stopping movement ACK admitted');movement.stopping=nil
v.x=3.001;check(not reaction(),'Minecraft ACK bypassed physical horizontal cap');v.x=1;v.z=6.001;check(not reaction(),'Minecraft ACK bypassed physical vertical cap');v.z=0
finish();MineCome._gameplay_movement=nil
-- Reproduce the undamaged walking rejection with the measured offset,
-- impulse, source age and low native body from the sustained Play trace.
do
 reset();begin()
 local body=npc(35,'fall_test')
 body.hp=0;body.pos.y=0
 local left,right=-1.415,.719
 function body:GetWorldBBox()
  return{x=left,y=-.30,z=-.142},{x=right,y=.29,z=.267}
 end
 entities={body}
 local feet={x=0,y=0,z=0}
 local owner={run=run,entity=player,id=player.id,allow_perspective=true,flight=true,body_hidden=true,
  sequence=6420,writes=120,last_owned=feet,latest={seq=6420,target=feet},segment={walk=.215,sampled_at=t-.031}}
 MineCome._gameplay_movement={active=owner}
 local impulse={x=-.051559,y=1.013294,z=-.056058}
 local function crossing(x)
  return MineCome.GameplayCombatIncomingAllowsReaction(run,owner,player,player.id,impulse,{x=x or 0,y=0,z=0})
 end
 check(not crossing(),'empty sample admitted')
 check(MineCome.GameplayCombatSample(run,1),'floor sample')
 t=t+.049658
 for _,flag in ipairs({'first','falling','gliding','riptide','minecart','boat','horse'})do
  owner.latest[flag]=true;check(not crossing(),'unsafe contact state '..flag);owner.latest[flag]=nil
 end
 owner.segment.walk=nil;check(not crossing(),'idle velocity admitted');owner.segment.walk=.215
 owner.lifecycle={};check(not crossing(),'lifecycle contact');owner.lifecycle=nil
 owner.body_hidden=false;check(not crossing(),'unowned body admitted');owner.body_hidden=true
 check(not crossing(.051),'position drift allowed')
 impulse.y=3.01;check(not crossing(),'horizontal cap');impulse.y=1.013294
 impulse.z=3.01;check(not crossing(),'vertical cap');impulse.z=-.056058
 body.hp=1;check(not crossing(),'live actor contact');body.hp=0
 right=-.35;check(not crossing(),'nearby box with no overlap');right=.719
 local replacement=npc(35,'fall_test');replacement.hp=0;replacement.GetWorldBBox=body.GetWorldBBox
 check(not crossing(),'replacement actor admitted');all[35]=body
 local allowed,reason=crossing()
 check(allowed and reason.reason=='floor_contact' and not reason.injury_age_ms and reason.guest_hurt_ack==0,'physical contact mistaken for hurt')
 local admitted=owner.body_contact.at
 t=t+.05;check(not crossing(),'stale walking segment admitted')
 owner.latest.stationary=true;owner.segment.sampled_at=t;check(crossing() and owner.body_contact.at==admitted,'contact renewed')
 t=t+.06;owner.segment.sampled_at=t;check(not crossing(),'old actor sample admitted')
 t=admitted+.451;owner.segment.sampled_at=t;check(MineCome.GameplayCombatSample(run,2),'contact resample')
 check(not crossing(),'persistent velocity kept alive by fresh samples')
 check(owner.contact_ticks==2 and not MineCome._gameplay_incoming.active.reaction_at,'unexpected health authorization')
 finish();MineCome._gameplay_movement=nil;all[35]=nil
end
-- The January Play stop had an unharmed player, a passing live actor
-- and a 0.46 m/s outward impulse. Only the box's longer horizontal side
-- was logged. Exercise an asymmetric box and a non-contact with the
-- same square Minecraft proxy. No hurt or movement is synthesized.
do
 reset();begin()
 local walker=npc(36,'passing_actor')
 local x,y,base=.563599,-.571289,.083282
 local half_x,half_y=.630371,.34
 function walker:GetWorldBBox()
  return{x=x-half_x,y=y-half_y,z=base},{x=x+half_x,y=y+half_y,z=base+1.686508}
 end
 entities={walker};walker.hp=95
 local feet={x=0,y=0,z=0}
 local owner={run=run,entity=player,id=player.id,allow_perspective=true,flight=true,body_hidden=true,
  sequence=3524,writes=474,last_owned=feet,latest={seq=3524,target={x=.028565,y=-.031982,z=-.000092}},segment={walk=.0557,sampled_at=t}}
 MineCome._gameplay_movement={active=owner}
 local impulse={x=-.206405,y=.41281,z=0}
 local function crossing()
  return MineCome.GameplayCombatIncomingAllowsReaction(run,owner,player,player.id,impulse,feet)
 end
 check(MineCome.GameplayCombatSample(run,1),'passing sample')
 t=t+.018646
 half_y=.16;check(not crossing(),'horizontal proxy mistaken for living contact');half_y=.34
 base=.5;check(not crossing(),'floating actor admitted');base=.083282
 local reverse=impulse;impulse={x=.206405,y=-.41281,z=0}
 check(not crossing(),'inward velocity counted as separation');impulse=reverse
 owner.latest.stationary=true;check(not crossing(),'no active step');owner.latest.stationary=false
 for _,v in ipairs({{x=-1.51,y=0,z=0},{x=-.4,y=0,z=.51},{x=.4,y=.5,z=0}})do
  impulse=v;check(not crossing(),'unrelated impact treated as a passing NPC')
 end
 impulse=reverse
 owner.last_owned={x=.011,y=0,z=0};check(not crossing(),'unexplained displacement');owner.last_owned=feet
 walker.hp=0;check(not crossing(),'actor died before readback');walker.hp=95
 owner.segment.sampled_at=t-.121;check(not crossing(),'old movement');owner.segment.sampled_at=t
 check(not owner.body_contact,'a refused motion started a contact lease')
 local replacement=npc(36,'passing_actor');replacement.GetWorldBBox=walker.GetWorldBBox
 check(not crossing(),'replacement standing actor admitted');all[36]=walker
 local allowed,reason=crossing()
 check(allowed and reason.reason=='actor_contact' and not reason.injury_age_ms and reason.guest_hurt_ack==0,'passing actor stopped the session')
 local admitted=owner.body_contact.at
 t=t+.05;check(crossing() and owner.body_contact.at==admitted,'live contact deadline renewed')
 t=admitted+.451;owner.segment.sampled_at=t;check(MineCome.GameplayCombatSample(run,2),'passing resample')
 check(not crossing(),'live contact gave unbounded permission')
 check(not MineCome._gameplay_incoming.active.reaction_at,'passing contact changed health authorization')
 finish();MineCome._gameplay_movement=nil;all[36]=nil
end
-- Tachov after the quest update. No guest movement or injury, then an
-- outward 0.31 m/s push. The log gives the longest side only, so vary
-- the actual Y extent separately to distinguish a near miss.
do
 reset();begin()
 local walker=npc(47,'tachov_brush');entities={walker}
 local x,y,base,w,ht=.30249,-.840820,.024612,1.0180664,1.78204
 local half_y
 function walker:GetWorldBBox()
  return{x=x-.27,y=y-(half_y or w*.5),z=base},{x=x+.27,y=y+(half_y or w*.5),z=base+ht}
 end
 local feet={x=0,y=0,z=0}
 local owner={run=run,entity=player,id=player.id,allow_perspective=true,flight=true,body_hidden=true,
  sequence=11628,applied=11628,writes=0,last_owned=feet,latest={seq=11628,stationary=true,target=feet,received=t}}
 MineCome._gameplay_movement={active=owner}
 local impulse={x=-.096092105,y=.298586607,z=0}
 local function crossing(v,pos)
  return MineCome.GameplayCombatIncomingAllowsReaction(run,owner,player,player.id,v or impulse,pos or feet)
 end
 check(MineCome.GameplayCombatSample(run,5312),'Tachov approach')
 t=t+.08;x,y,base,w,ht=.294434,-.718018,.00827,.869629,1.799866
 check(MineCome.GameplayCombatSample(run,5313),'Tachov brush')
 local samples=MineCome._gameplay_combat.active.samples
 local prev=samples[5312];samples[5312]=nil
 check(not crossing(),'unobserved approach admitted');samples[5312]=prev
 local _,a=next(prev.actors);local ox,oy=a.x,a.y
 a.x=x;a.y=y;check(not crossing(),'motionless NPC admitted')
 a.y=y+.1;check(not crossing(),'receding NPC admitted');a.x=ox;a.y=oy
 half_y=.20;check(not crossing(),'proxy overlap alone admitted');half_y=nil
 owner.latest.received=t-.16;check(not crossing(),'old pose admitted');owner.latest.received=t-.01141
 owner.dialogue={};check(not crossing(),'dialogue still owned');owner.dialogue=nil
 owner.applied=0;check(not crossing(),'unsettled guest admitted');owner.applied=11628
 for _,v in ipairs({{x=.09,y=-.29,z=0},{x=.09,y=.81,z=0},{x=-.1,y=.3,z=.16},{x=-.03,y=.1,z=0}})do
  check(not crossing(v),'wrong impulse admitted at rest')
 end
 check(not crossing(nil,{x=.011,y=0,z=0}),'pre-existing drift admitted')
 local replacement=npc(47,'tachov_brush');replacement.GetWorldBBox=walker.GetWorldBBox
 check(not crossing(),'replacement NPC admitted');all[47]=walker
 check(not owner.body_contact,'stationary refusal started a contact')
 local allowed,reason=crossing()
 check(allowed and reason.reason=='stationary_actor_contact' and not reason.injury_age_ms and reason.guest_hurt_ack==0,
       'a verified passing NPC stopped a stationary player')
 local admitted=owner.body_contact.at
 t=t+.04;y=-.665
 check(crossing(nil,{x=-.006,y=.02,z=0}) and owner.body_contact.at==admitted,'small follow-through or original deadline lost')
 check(not crossing(nil,{x=-.006,y=.04,z=0}),'excessive follow-through allowed')
 t=admitted+.451;owner.latest.received=t;check(MineCome.GameplayCombatSample(run,5314),'Tachov resample')
 check(not crossing(),'stationary brush extended past deadline')
 check(not MineCome._gameplay_incoming.active.reaction_at and owner.writes==0,'brush authorized a hit or position write')
 finish();MineCome._gameplay_movement=nil;all[47]=nil
end
-- On the next Play visit, actor 1 closed by 15.56 cm in the final
-- two samples. Reproduce the measured velocity and centres. Native
-- logs retain only the larger box width, so vary the other extent
-- and sample interval rather than assuming either from the log.
do
 reset();begin()
 local walker=npc(48,'tachov_exit');entities={walker}
 local x,y,width,hz,height=.711914,.376709,.974365,.012451,1.756058
 local half_y=.35
 function walker:GetWorldBBox()
  return{x=x-width/2,y=y-half_y,z=hz},{x=x+width/2,y=y+half_y,z=hz+height}
 end
 local feet={x=0,y=0,z=0}
 local owner={run=run,entity=player,id=player.id,allow_perspective=true,flight=true,body_hidden=true,
  sequence=685,applied=684,writes=1,last_owned=feet,latest={seq=685,stationary=true,target=feet,received=t}}
 MineCome._gameplay_movement={active=owner}
 local impulse={x=-.619393,y=-.597734,z=0}
 local function crossing(v)
  return MineCome.GameplayCombatIncomingAllowsReaction(run,owner,player,player.id,v or impulse,feet)
 end
 check(MineCome.GameplayCombatSample(run,304),'approach after rising')
 t=t+.09;owner.latest.received=t
 x,y,width,hz,height=.51355,.398193,1.135498,.025917,1.73288
 check(MineCome.GameplayCombatSample(run,305),'fast outward contact')
 local samples=MineCome._gameplay_combat.active.samples
 local before=samples[304];local _,prior=next(before.actors)
 before.time=t-.19;check(not crossing(),'slow approach caused faster push');before.time=t-.09
 local old=prior.x
 prior.x=x+.06;check(not crossing(),'box jitter allowed fast push')
 prior.x=x+1;check(not crossing(),'jump in approach admitted')
 prior.x=old
 half_y=.08;check(not crossing(),'square proxy incorrectly authorized fast contact');half_y=.35
 x=.74;check(not crossing(),'distant readback admitted');x=.51355
 for _,v in ipairs({{x=-.9,y=0,z=0},{x=-1.21,y=-.9,z=0},{x=.619393,y=.597734,z=0}})do
  check(not crossing(v),'sideways, excessive or inward push admitted')
 end
 check(not owner.body_contact,'rejected fast approach established a lease')
 local ok,r=crossing()
 check(ok and r.reason=='stationary_actor_contact' and not r.injury_age_ms and r.guest_hurt_ack==0,
       'verified brisk separation stopped the player')
 local admitted=owner.body_contact.at
 t=t+.04;check(crossing() and owner.body_contact.at==admitted,'fast contact lease drift')
 before.time=t-.23;check(not crossing(),'repeated push outran earlier approach')
 check(owner.writes==1 and owner.contact_ticks==2 and not MineCome._gameplay_incoming.active.reaction_at,
       'contact moved or damaged the player')
 finish();MineCome._gameplay_movement=nil;all[48]=nil
end
-- One unchanged actor and seven replacements per sample. Raw IDs, soul
-- IDs and names repeat, but each replacement has a distinct native entity.
reset();begin()
for seq=1,40 do
 entities={a};for id=2,8 do entities[id]=npc(id,'traveller_'..id)end
 t=t+.1;check(MineCome.GameplayCombatSample(run,seq),'large route identity sample failed')
 local combat=MineCome._gameplay_combat.active;local identities=MineCome._gameplay_incoming.active.identities
 local count=0;for id in pairs(identities)do count=count+1;check(combat.actors[id],'orphaned incoming name')end
 check(count<=256 and identities[1] and identities[1+7*seq],'generation lost, reused or unbounded')
end
finish()
print('Minecraft hurt ACK window ownership, coalescing, expiry and idempotent replay passed')
