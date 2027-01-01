-- Standalone native API simulations: no actual-game claim.
local clock,logs,timers,next_timer,damage_calls,ray_hits,entities=0,{}, {},0,0,{},{}
local last_ray,last_origin,last_mask,on_ray
local lock_names={'wh_cs_playermaxopponentdistancetolock','wh_cs_playermaxopponentdistancetounlock','wh_cs_playerunlocktimeout'}
local defaults={4,7,3};local cvars,writes={},{};local cvar_behavior
for i,name in ipairs(lock_names)do cvars[name]=defaults[i]end
local function require_true(v,m)if not v then error(m,2)end end
local function npc(raw,y)
 local e={class='NPC',id=raw,raw=raw,this={id='wuid-'..raw},health=100,max_health=100,dead=false,pos={x=0,y=y,z=0}}
 e.soul={};e.actor={}
 function e:GetRawId()return self.raw end
 function e:GetWorldPos()return self.pos end
 function e:GetWorldBBox()return{x=self.pos.x-.3,y=self.pos.y-.3,z=0},{x=self.pos.x+.3,y=self.pos.y+.3,z=1.8}end
 function e.soul:GetId()return raw+1000 end
 function e.soul:GetState(name)require_true(name=='health','nonhealth read');return e.health end
 function e.soul:DealDamage(stamina,health,attacker,reaction)
  require_true(stamina==0 and attacker==player.this.id and attacker~=player.id and type(reaction)=='boolean','damage must attribute WUID, not entity handle')
  e.upright=reaction
  damage_calls=damage_calls+1;e.health=math.max(0,e.health-health)
 end
 function e.actor:GetMaxHealth()return e.max_health end
 function e.actor:IsDead()return e.dead end
 return e
end
player=npc(99,0);player.pos={x=0,y=0,z=0}
ent_all=7
System={GetCurrTime=function()return clock end,LogAlways=function(s)logs[#logs+1]=s end,GetEntitiesInSphere=function()return entities end}
System.GetEntity=function(id)for _,e in pairs(entities)do if e.id==id then return e end end end
System.GetCVar=function(name)return cvars[name]end
System.SetCVar=function(name,value)
 require_true(cvars[name]~=nil,'unknown/non-player CVar written');writes[#writes+1]={name=name,value=value}
 if cvar_behavior then return cvar_behavior(name,value)end;cvars[name]=value
end
Script={SetTimerForFunction=function(ms,name,data)next_timer=next_timer+1;timers[next_timer]={name=name,data=data};return next_timer end,KillTimer=function(id)timers[id]=nil end}
Physics={RayWorldIntersection=function(origin,direction,count,mask,skip1,skip2,out)
 last_ray=direction;last_origin=origin;last_mask=mask
 require_true(skip1==player.id and skip2~=player.id or skip1 and skip1~=player.id and skip2==player.id,'ray excluded wrong entities')
 if on_ray then on_ray()end
 for i,h in ipairs(ray_hits)do out[i]=h end;return #ray_hits
end}
MineCome={GameplayMovementCombatView=function()return{origin={x=0,y=0,z=1.6},direction={x=0,y=1,z=0},entity=player,id=player.id}end}
dofile(MINECOME_MODULE_PATH)
local run=string.rep('a',32)
local function start()clock=clock+3;require_true(MineCome.GameplayCombatBegin(run,10000,16,8),'begin failed');for _,name in ipairs(lock_names)do require_true(cvars[name]==0,'lock policy not admitted')end end
local function sample(seq)require_true(MineCome.GameplayCombatSample(run,seq),'sample failed')end
local function hit(seq,token,source,fraction)
 return MineCome.GameplayCombatHit(run,seq,token or 1,source or 1,fraction or .1,0,0,1.6,0,1.7,1.6)
end
local function restored()for i,name in ipairs(lock_names)do require_true(cvars[name]==defaults[i],'lock baseline not restored')end end
local function finish()require_true(MineCome.GameplayCombatEnd(run),'cleanup failed');require_true(next(timers)==nil,'timer leaked');restored();require_true(logs[#logs]:match('"lock_policy_restored":true'),'lock cleanup not recorded')end
local player_this=player.this;player.this=nil
require_true(not MineCome.GameplayCombatBegin(run,10000,16,8),'missing attacker WUID admitted');player.this=player_this
do
 local person=npc(7,2);entities={person};start()
 MineCome.GameplayDialogueHint=function(r)assert(r==run);return person,'person_1' end
 sample(1);require_true(logs[#logs]:match('"talk_token":1,"talk_key":"person_1"'),'talk actor missing')
 local i=1
 for _,fn in ipairs({function()return npc(7,2),'other' end,function()return person,'bad"' end,function()error('absent')end})do
  i=i+1;clock=clock+.1;MineCome.GameplayDialogueHint=fn;sample(i)
  require_true(not logs[#logs]:match('talk_'),'stale talk prompt published')
 end
 MineCome.GameplayDialogueHint=nil;finish()
end
local a=npc(1,2);entities={a};start();sample(1)
require_true(logs[#logs]:match('"token":1') and logs[#logs]:match('"max_health":100'),'missing real actor snapshot')
require_true(hit(1),'accepted melee failed');require_true(a.health==90 and damage_calls==1,'damage did not scale native maxHP')
require_true(hit(1),'duplicate acknowledgement failed');require_true(a.health==90 and damage_calls==1,'duplicate attack applied')
clock=clock+.1;sample(2);a.health=500;a.max_health=500;require_true(hit(2,1,2,.1),'scaled hit failed');require_true(a.health==450,'maxHP normalization wrong')
finish()
-- A square Minecraft proxy is wider than a rectangular native box. Its front
-- surface is only an aim hint; scenery must be traced to actual native contact.
a=npc(1,2);entities={a}
function a:GetWorldBBox()return{x=-.6,y=1.7,z=0},{x=.6,y=2.3,z=1.8}end
start();sample(1)
require_true(MineCome.GameplayCombatHit(run,1,1,1,.1,0,0,1.6,0,1.4,1.6),'rectangular native target rejected')
require_true(a.health==90 and math.abs(last_ray.y-1.7)<.00001,'native contact or scenery ray used proxy face');finish()
-- Same reused native ID / persistent soul ID must not retarget another object.
a=npc(1,2);entities={a};start();sample(1);entities={npc(1,2)}
local before_reuse=damage_calls;local ok,why=hit(1);require_true(ok and why=='target_changed','recycled actor ID accepted');require_true(damage_calls==before_reuse,'recycled actor was damaged')
clock=clock+.1;sample(2);require_true(logs[#logs]:match('"token":2'),'generation reused');finish()
-- An occluder closer than the intended NPC prevents an otherwise valid hit.
entities={npc(1,2)};start();sample(1);ray_hits={{dist=1,pos={x=0,y=1,z=1.6}}}
ok,why=hit(1);require_true(ok and why=='occluded','wall ignored');ray_hits={};finish()
-- Origin, aim, expiry and malformed payloads fail before a native setter.
entities={npc(1,2)};start();sample(1)
ok,why=MineCome.GameplayCombatHit(run,1,1,1,.1,1,0,1.6,0,1.7,1.6);require_true(ok and why=='view_changed','wrong eye accepted')
ok,why=MineCome.GameplayCombatHit(run,2,1,1,0/0,0,0,1.6,0,1.7,1.6);require_true(ok and why=='invalid_hit','NaN accepted')
clock=clock+.301;ok,why=hit(3);require_true(ok and why=='stale_target','stale snapshot accepted');finish()
-- Setters which throw after changing state must never be retried.
a=npc(1,2);entities={a};start();sample(1)
function a.soul:DealDamage(_,damage)damage_calls=damage_calls+1;a.health=a.health-damage;error('unknown setter outcome')end
ok,why=hit(1);require_true(ok and why=='damage_unconfirmed','unknown outcome promoted to success')
local once=damage_calls;hit(1);require_true(damage_calls==once,'unknown outcome retried');finish()
-- Damage is capped at currentHP; nothing heals/overflows with a strong attack.
a=npc(1,2);entities={a};start();sample(1);require_true(hit(1,1,1,50),'strong melee rejected');require_true(a.health==0,'strong melee did not kill');finish()
-- Loss of the original player cancels the lease without writing health.
entities={npc(1,2)};start();local original=player;player=npc(100,0)
local before=damage_calls;ok,why=MineCome.GameplayCombatSample(run,1);require_true(not ok and why=='player_changed','player identity change ignored');require_true(next(timers)==nil and before==damage_calls,'identity cleanup failed');player=original
-- WUID changes must not silently reattribute an otherwise unchanged handle.
entities={npc(1,2)};start();sample(1);local saved_wuid=player.this.id;before=damage_calls
player.this.id='replacement-wuid';ok,why=hit(1)
require_true(not ok and why=='player_changed' and damage_calls==before and next(timers)==nil,'changed attacker WUID admitted');player.this.id=saved_wuid
entities={npc(1,2)};start();sample(1);before=damage_calls
on_ray=function()player.this.id='replacement-wuid'end;ok,why=hit(1);on_ray=nil
require_true(ok and why=='target_changed' and damage_calls==before,'WUID changed during ray was used');player.this.id=saved_wuid;finish()
-- A spin hit uses previous and contact feet. The movement fixture separately
-- exercises the one-use grant and its ownership recheck.
do
 local saved_view=MineCome.GameplayMovementCombatView
 MineCome.GameplayMovementCombatView=function()error('spin used camera aim')end
 local ready,owned,taken
 MineCome.GameplayMovementTakeRiptide=function(id,e,handle,origin)
  require_true(id==run and e==player and handle==player.id and origin.x==0 and origin.y==0 and origin.z==0,'wrong movement owner or feet')
  taken=taken+1;if not ready then return nil end
  ready=false;return function()return owned end
 end
 local function spin_hit(seq,y,z,flag)
  return MineCome.GameplayCombatHit(run,seq,1,1,.25,0,0,0,0,y or 1.5,z or 0,flag)
 end
 local function setup(y)
  a=npc(1,y or 2);entities={a};ready=true;owned=true;taken=0;last_ray=nil;before=damage_calls;start()
 end
 setup();sample(1);require_true(spin_hit(1,1.5,0,true),'spin contact failed')
 require_true(a.health==75 and damage_calls==before+1 and last_mask==ent_all and last_origin.z==.3 and
  math.abs(last_ray.y-1.7)<.000001 and last_ray.z==0,'spin did not ray from body centre to real actor bounds')
 local receipt=logs[#logs];require_true(spin_hit(1,1.5,0,true) and logs[#logs]==receipt and taken==1,'duplicate spin reacquired movement')
 ok,why=spin_hit(2,1.5,0,true);require_true(ok and why=='view_changed' and damage_calls==before+1,'same spin damaged twice');finish()
 for _,bad in ipairs({false,1,'true'})do
  setup();sample(1);ok,why=spin_hit(1,1.5,0,bad)
  require_true(ok and why=='invalid_hit' and taken==0 and a.health==100,'nonliteral spin flag accepted');finish()
 end
 for _,fault in ipairs({'unmarked','stale','too_far','sample_miss','current_miss','face','above','below','width','blocked','malformed','changed','replaced','lost_owner','setter'})do
  setup(fault=='too_far' and 4.2 or 2);local y,z,expected=1.5,0,'out_of_reach'
  if fault=='sample_miss'then a.pos.y=3
  elseif fault=='width'then function a:GetWorldBBox()return{x=.31,y=1,z=0},{x=.5,y=2,z=1.8}end end
  sample(1)
  if fault=='unmarked'then ready=false;expected='view_changed'
  elseif fault=='stale'then clock=clock+.301;expected='stale_target'
  elseif fault=='too_far'then y=4.011
  elseif fault=='sample_miss'then a.pos.y=2
  elseif fault=='current_miss'then a.pos.y=3
  elseif fault=='face'then y=1.4
  elseif fault=='above'then z=1.8
  elseif fault=='below'then z=-.6
  elseif fault=='blocked'then ray_hits={{dist=1,pos={x=0,y=1,z=.3}}};expected='occluded'
  elseif fault=='malformed'then ray_hits={{dist=1,pos={x=0,y=1,z=1.6}}};expected='occlusion_unknown'
  elseif fault=='changed'then on_ray=function()a.pos.y=3 end;expected='target_changed'
  elseif fault=='replaced'then on_ray=function()entities={npc(1,2)}end;expected='target_changed'
  elseif fault=='lost_owner'then on_ray=function()owned=false end;expected='view_changed'
  elseif fault=='setter'then expected='damage_unconfirmed';function a.soul:DealDamage(_,amount)damage_calls=damage_calls+1;a.health=a.health-amount;error('changed then failed')end end
  ok,why=spin_hit(1,y,z,true);on_ray=nil;ray_hits={}
  require_true(ok and why==expected,'wrong spin refusal for '..fault..': '..tostring(why))
  spin_hit(1,y,z,true)
  if fault=='blocked' or fault=='setter'then spin_hit(2,y,z,true)end
  require_true(a.health==(fault=='setter' and 75 or 100) and damage_calls==before+(fault=='setter' and 1 or 0),'rejected or ambiguous spin replayed: '..fault)
  finish()
 end
 MineCome.GameplayMovementTakeRiptide=nil;MineCome.GameplayMovementCombatView=saved_view
end
-- One crosshair strike, with separately checked off-axis sword sweep targets.
do
 local primary,side,other
 local function setup()
  primary=npc(1,2);side=npc(2,2);side.pos.x=.9;other=npc(3,2.4);other.pos.x=-.9
  entities={primary,side,other};before=damage_calls;start()
 end
 local function strike(seq,packed,x,y,z,amount)
  return MineCome.GameplayCombatHit(run,seq,1,1,amount or .1,0,0,1.6,0,1.7,1.6,nil,x or 0,y or 0,z or 0,packed)
 end
 local function row(id,result,from,to)
  return '{"token":'..id..',"result":"'..result..'","before":'..(from or 'null')..',"after":'..(to or 'null')..'}'
 end
 local function check_rows(expected,context)
  local s=logs[#logs]
  require_true(s:find('"event":"hit","result":"damaged"',1,true) and s:find(',"sweep":['..expected..']}',1,true),'wrong sweep receipt for '..(context or expected)..': '..s)
  require_true(#s<4000,'sweep receipt too large')
 end
 setup();side.max_health=200;sample(1)
 local packed='3:2e-1;2:0.125'
 require_true(strike(1,packed),'sweep rejected')
 check_rows(row(3,'damaged',100,80)..','..row(2,'damaged',100,75))
 require_true(primary.health==90 and other.health==80 and side.health==75 and damage_calls==before+3,'sweep normalization or ordering')
 local receipt=logs[#logs]
 require_true(strike(1,packed) and logs[#logs]==receipt and damage_calls==before+3,'sweep replay changed outcome');finish()
 setup()
 for id=4,8 do local e=npc(id,2.4);e.pos.x=.1*id;entities[id]=e end
 sample(1);local expected={}
 for id=8,2,-1 do expected[#expected+1]=row(id,'damaged',100,0)end
 require_true(strike(1,'8:50;7:50;6:50;5:50;4:50;3:50;2:50',0,0,0,50),'full lethal sweep rejected')
 check_rows(table.concat(expected,','));require_true(damage_calls==before+8,'lethal sweep count differs');finish()
 -- Invalid tails fail the entire attack. A replay cannot turn a rejected
 -- prefix into an ordinary primary strike or acquire a spin grant.
 setup();sample(1);local seq=0
 for _,bad in ipairs({'','1:0.2','0:0.2','2:0','2:-1','2:51','2:1e999','2:nan','2:0.1;;3:0.1','2:0.1;','2:1;2:1',
                      '2:1;4:1','2:1;01:1','2:1;3:1junk','2:1;3:1;4:1;5:1;6:1;7:1;8:1;9:1',string.rep('2',513),false})do
  seq=seq+1;ok,why=strike(seq,bad);require_true(ok and why=='invalid_hit','invalid sweep admitted: '..tostring(bad))
  hit(seq);require_true(not logs[#logs]:find('"sweep"') and damage_calls==before,'bad sweep promoted on replay')
 end
 for _,coords in ipairs({{.3,.3,0},{0,0,-1.01},{0,0,1.91},{0/0,0,0}})do
  seq=seq+1;ok,why=strike(seq,'2:.1',coords[1],coords[2],coords[3]);require_true(ok and why=='invalid_hit','invalid sweep feet')
 end
 local function malformed(spin,...)
  seq=seq+1;ok,why=MineCome.GameplayCombatHit(run,seq,1,1,.1,0,0,1.6,0,1.7,1.6,spin,...)
  require_true(ok and why=='invalid_hit' and damage_calls==before,'bad sweep arity or spin admitted')
 end
 malformed(true,0,0,0,'2:.1');malformed(nil,0,0,0);malformed(nil,0,0,0,'2:.1',nil);finish()
 for _,fault in ipairs({'blocked','replaced','no_damage','unknown','false'})do
  setup();sample(1)
  if fault=='blocked'then ray_hits={{dist=1,pos={x=0,y=1,z=1.6}}}
  elseif fault=='replaced'then on_ray=function()entities[1]=npc(1,2)end
  else
   function primary.soul:DealDamage()
    damage_calls=damage_calls+1
    if fault~='no_damage'then primary.health=90;if fault=='false'then return false end;error('unknown outcome')end
   end
  end
  require_true(strike(1,packed) and not logs[#logs]:find('"sweep"') and side.health==100 and other.health==100,'unconfirmed primary swept: '..fault)
  ray_hits={};on_ray=nil;finish()
 end
 -- Secondary geometry is a strict overlap with the expanded square proxy,
 -- and a strict distance from feet, both at sampling and again at impact.
 for _,fault in ipairs({'source','current','horizontal','vertical','feet','changed_feet','stale','dead','replaced','primary_changed','moved','player','lock','occluded','unknown','after_ray','age','view'})do
  setup();entities={primary,side};local expected='out_of_reach'
  if fault=='source'then side.pos.x=1.9
  elseif fault=='stale'then side.dead=true
  elseif fault=='vertical'then side.pos.x=.5;function side:GetWorldBBox()return{x=.2,y=1.7,z=2.05},{x=.8,y=2.3,z=3.85}end end
  sample(1)
  if fault=='source'then side.pos.x=.9
  elseif fault=='current'then side.pos.x=1.9
  elseif fault=='horizontal'then side.pos.x=1.6
  elseif fault=='feet'then side.pos.x=0;side.pos.y=3
  elseif fault=='changed_feet'then player.pos.y=-.2;side.pos.x=0;side.pos.y=2.85
  elseif fault=='stale'then side.dead=false;expected='stale_target'
  elseif fault=='dead'then side.dead=true;expected='target_changed'
  elseif fault=='view'then player.pos.x=.36;expected='view_changed'
  elseif fault~='vertical'then
   local results={player='view_changed',lock='view_changed',occluded='occluded',unknown='occlusion_unknown',age='stale_target',after_ray='view_changed'}
   expected=results[fault] or 'target_changed'
   on_ray=function()
    if last_ray.x<=0 then return end
    if fault=='replaced'then entities[2]=npc(2,2)
    elseif fault=='primary_changed'then entities[1]=npc(1,2)
    elseif fault=='moved'then side.pos.x=1.1
    elseif fault=='player'then player.this.id='different-player'
    elseif fault=='lock'then cvars[lock_names[1]]=4
    elseif fault=='age'then clock=clock+.301
    elseif fault=='after_ray'then player.pos.x=.36
    elseif fault=='occluded'then ray_hits={{dist=math.sqrt(.9^2+2^2+.7^2)/2,pos={x=.45,y=1,z=1.25},normal={x=0,y=1,z=0}}}
    elseif fault=='unknown'then ray_hits={{dist=1,pos={x=1,y=0,z=0}}}end
   end
  end
  require_true(strike(1,'2:.1'),'sweep failed: '..fault)
  check_rows(row(2,expected),fault);require_true(damage_calls==before+1 and primary.health==90 and side.health==100,'rejected bystander damaged: '..fault)
  on_ray=nil;ray_hits={};player.this.id=saved_wuid;player.pos.x=0;player.pos.y=0;cvars[lock_names[1]]=0;finish()
 end
 -- The sample and current midpoint may differ. Only the new ray is blocked.
 setup();sample(1);side.pos.x=1.1
 local rays=0
 on_ray=function()
  rays=rays+1;ray_hits={}
  if last_ray.x>1 then ray_hits={{dist=math.sqrt(1.1^2+2^2+.7^2)/2,pos={x=.55,y=1,z=1.25},normal={x=0,y=1,z=0}}}end
 end
 strike(1,'2:.1;3:.25');check_rows(row(2,'occluded')..','..row(3,'damaged',100,75))
 require_true(rays==4 and damage_calls==before+2,'missing sweep midpoint or blocked sibling');on_ray=nil;ray_hits={};finish()
 -- A body in the second exclusion slot can block a ray aimed at its
 -- own centre. Keep that actor first and keep testing walls inside it.
 local native_ray=Physics.RayWorldIntersection
 ent_living=2
 for _,wall in ipairs({false,true})do
  setup();sample(1)
  local checked=0
  Physics.RayWorldIntersection=function(o,d,n,mask,first,second,out)
   if d.x==0 then return native_ray(o,d,n,mask,first,second,out)end
   require_true(first==side.id and second==player.id and mask==5,'missed native sweep exclusions')
   checked=checked+1
   if not wall then return 0 end
   out[1]={dist=math.sqrt(.9^2+2^2+.7^2)*.99,pos={x=.891,y=1.98,z=.907},normal={x=1,y=0,z=0}}
   return 1
  end
  strike(1,'2:.1');check_rows(wall and row(2,'occluded') or row(2,'damaged',100,90))
  require_true(checked==1 and side.health==(wall and 100 or 90),'sweep missed self mask or wall')
  finish()
 end
 Physics.RayWorldIntersection=native_ray;ent_living=nil
 setup();sample(1)
 function side.soul:DealDamage()damage_calls=damage_calls+1;side.health=80;error('uncertain side damage')end
 function other.soul:DealDamage()damage_calls=damage_calls+1 end
 strike(1,'2:.2;3:.1');check_rows(row(2,'damage_unconfirmed',100,80)..','..row(3,'no_damage',100,100))
 receipt=logs[#logs];hit(1);require_true(damage_calls==before+3 and logs[#logs]==receipt,'partial sweep retried');finish()
 setup();sample(1)
 function side.soul:DealDamage()damage_calls=damage_calls+1;side.health=-1;entities[3]=npc(3,2.4)end
 strike(1,'2:.1;3:.1');check_rows(row(2,'damage_unconfirmed',100)..','..row(3,'target_changed'))
 require_true(damage_calls==before+2 and entities[3].health==100 and other.health==100,'setter retargeted a replacement');finish()
 setup();sample(1)
 function primary.soul:DealDamage()damage_calls=damage_calls+1;primary.health=1000001 end
 ok,why=strike(1,'2:.1')
 require_true(ok and why=='damage_unconfirmed' and logs[#logs]:match('"after":null') and not logs[#logs]:find('"sweep"') and damage_calls==before+1,'invalid primary readback promoted');finish()
end
-- Maximum actor snapshots fit the engine's4095-byte log ceiling.
entities={};for i=1,8 do entities[i]=npc(i,2+i*.1)end;start();sample(1);require_true(#logs[#logs]<4000,'native log truncation risk');finish()
-- Baselines and all three APIs are required before any write or timer.
local set_cvar=System.SetCVar;local get_cvar=System.GetCVar
for _,missing in ipairs({'GetCVar','SetCVar'})do local saved=System[missing];System[missing]=nil;local n=#writes
 require_true(not MineCome.GameplayCombatBegin(run,10000,16,8) and #writes==n and next(timers)==nil,'missing CVar API mutated state');System[missing]=saved
end
for _,bad in ipairs({'4',false,0/0,math.huge})do cvars[lock_names[3]]=bad;local n=#writes
 require_true(not MineCome.GameplayCombatBegin(run,10000,16,8) and #writes==n and next(timers)==nil,'invalid CVar baseline mutated state')
end
cvars[lock_names[3]]=nil;local n=#writes
require_true(not MineCome.GameplayCombatBegin(run,10000,16,8) and #writes==n,'absent CVar baseline mutated state');cvars[lock_names[3]]=3
-- A setter may throw after changing state. Restore exact owned values once,
-- without continuing later settings or starting a usable combat session.
cvar_behavior=function(name,value)cvars[name]=value;if name==lock_names[2] and value==0 then error('setter changed then threw')end end
local ok,why=MineCome.GameplayCombatBegin(run,10000,16,8)
require_true(not ok and why=='lock_policy_setup_failed' and next(timers)==nil,'partial setter failure admitted')
restored();require_true(logs[#logs]:match('"lock_policy_restored":true'),'partial setup restoration missing');cvar_behavior=nil
-- Ignored setter/readback mismatch restores other owned settings.
cvar_behavior=function(name,value)if name~=lock_names[2]then cvars[name]=value end end
require_true(not MineCome.GameplayCombatBegin(run,10000,16,8),'ignored setter admitted');restored();cvar_behavior=nil
-- The lease restores policy even without an explicit end.
start();clock=clock+2.1;local timer_id,data=next(timers);timers[timer_id]=nil;MineCome_GameplayCombatTick(data.data)
require_true(next(timers)==nil and logs[#logs]:match('lease_expired') and logs[#logs]:match('"lock_policy_restored":true'),'lease failed policy cleanup');restored()
-- Timer admission failure occurs before any policy write.
local set_timer=Script.SetTimerForFunction;Script.SetTimerForFunction=function()return nil end;n=#writes
require_true(not MineCome.GameplayCombatBegin(run,10000,16,8) and #writes==n,'failed timer mutated CVar policy');Script.SetTimerForFunction=set_timer
-- Preserve exact non-default baselines, including a pre-existing zero.
defaults={0,2.25,9};for i,name in ipairs(lock_names)do cvars[name]=defaults[i]end;start();finish()
defaults={4,7,3};for i,name in ipairs(lock_names)do cvars[name]=defaults[i]end
-- Foreign changes must be preserved; restore only settings still owned by us.
start();cvars[lock_names[2]]=11
ok,why=MineCome.GameplayCombatSample(run,1)
require_true(not ok and why=='lock_policy_changed' and cvars[lock_names[2]]==11 and cvars[lock_names[1]]==4 and cvars[lock_names[3]]==3,'foreign CVar overwritten or owned settings leaked')
require_true(logs[#logs]:match('"lock_policy_restored":false') and not MineCome.GameplayCombatEnd(run),'incomplete policy cleanup claimed success')
require_true(not MineCome.GameplayCombatBegin(run,10000,16,8),'new session admitted with unconfirmed prior restoration')
-- New process simulation resets ownership after deliberately foreign-state tests.
local function reset_policy_state()
 MineCome._gameplay_combat.active=nil;MineCome._gameplay_combat.last=nil
 System.GetCVar=get_cvar;System.SetCVar=set_cvar;cvar_behavior=nil
 for i,name in ipairs(lock_names)do cvars[name]=defaults[i]end
end
reset_policy_state()
-- Revalidate after the engine ray, before a damage setter.
entities={npc(1,2)};start();sample(1);before=damage_calls
on_ray=function()cvars[lock_names[1]]=8 end;ok,why=hit(1);on_ray=nil
require_true(not ok and why=='lock_policy_changed' and damage_calls==before and cvars[lock_names[1]]==8,'changed lock policy allowed native damage or was overwritten')
reset_policy_state()
-- Replaced CVar APIs have no ownership; never use foreign setters for cleanup.
start();local foreign_calls=0;System.SetCVar=function()foreign_calls=foreign_calls+1 end
require_true(not MineCome.GameplayCombatEnd(run) and foreign_calls==0 and logs[#logs]:match('"lock_policy_restored":false'),'foreign setter used or unconfirmed cleanup hidden')
reset_policy_state()
-- Real-arrow contract: contiguous segments independent of the current eye after
-- launch, nearest native obstruction, exact actor generations and one setter.
local arrow=string.rep('b',32)
local function trace(seq,id,segment,from,to)
 return MineCome.GameplayProjectileTrace(run,seq,id or arrow,segment or 1,0,from or 0,1.6,0,to or 3,1.6)
end
local function impact(seq,id,segment,actor_token,fraction)
 return MineCome.GameplayProjectileImpact(run,seq,id or arrow,segment or 1,actor_token or 1,fraction or .25)
end
local function projectile_receipt(event,result)
 local text=logs[#logs];require_true(text:match('"event":"'..event..'"') and text:match('"result":"'..result..'"'),'projectile receipt differs: '..text)
 require_true(#text<4000,'projectile log exceeded native limit');return text
end
-- Native animation is independent of the informed AI. A fresh, surviving
-- victim may receive one directed event only after verified damage.
do
 local make,ai=table.MakeFromType,XGenAIModule
 local old_attack=enum_crime_attackKind;enum_crime_attackKind={armed=8,unarmed=4,missile=7}
 for _,mode in ipairs({'melee','female','suppressed','ranged','fatal','missing','non_npc','immune','wrong_recipient','replace','changed_wuid','typed_error','throw','decline'})do
  local unit=npc(1,2);entities={unit};start();sample(1)
  local reports,seen=0;local calls=damage_calls
  table.MakeFromType=function(name,record)
   if mode=='typed_error' then error('typed event missing')end
   if name=='switch:stimulus:hit' then return record end
  end
  XGenAIModule={SendMessageToEntityData=function(id,name,data)
   reports=reports+1
   seen={id=id,name=name,kind=data.kind,target=data.victim,direct=data.directHit,source=data.attacker,strength=data.hitStrength,health=unit.health}
   if mode=='throw' then error('AI unavailable')end
   if mode=='decline' then return false end
  end}
  if mode=='missing' then XGenAIModule=nil end
  if mode=='non_npc' then unit.class='Horse' end
  if mode=='female' then unit.class='NPC_Female'end
  if mode=='suppressed' then function unit.soul:HasScriptContext(k)return k=='crime_disableHitFromPlayerReaction'end end
  if mode=='wrong_recipient' then unit.this=player.this end
  if mode=='immune' then function unit.soul:DealDamage()damage_calls=damage_calls+1 end end
  if mode=='replace' or mode=='changed_wuid' then
   local original=unit.soul.DealDamage
   function unit.soul:DealDamage(...)
    original(self,...)
    if mode=='replace' then entities={npc(1,2)}else unit.this.id='new-soul'end
   end
  end
  if mode=='ranged' then
   require_true(trace(1) and impact(2) and impact(2),'duplicate impact ack')
  else
   require_true(hit(1,1,1,mode=='fatal' and 1 or .1) and hit(1),'duplicate melee ack')
  end
  local live=mode=='melee' or mode=='female' or mode=='ranged'
  local requested=live or mode=='throw' or mode=='decline'
  local state=MineCome._gameplay_combat.active
  require_true(damage_calls==calls+1 and reports==(requested and 1 or 0),'reaction delivery differed for '..mode)
  if mode~='immune'then require_true(unit.upright==(mode~='non_npc' and mode~='fatal'),'unexpected forced reaction '..mode) end
  require_true((state.ai_events or 0)==(live and 1 or 0),'false AI delivery '..mode)
  if requested then
   require_true(seen.name=='switch:stimulus:hit' and seen.target==unit.this.id and seen.direct==true and seen.id==unit.this.id and seen.source==player.this.id and
    seen.kind==(mode=='ranged' and 7 or 8) and seen.strength==3 and seen.health==unit.health and
    unit.health==(mode=='ranged' and 75 or 90),'wrong hit kind or recipient '..mode)
  end
  finish()
 end
 -- A sweep or a piercing bolt can hit more than one person. Send one
 -- event per verified victim. Replayed acknowledgements and later fire
 -- ticks must not look like fresh assaults.
 local seen={}
 table.MakeFromType=function(name,record)if name=='switch:stimulus:hit' then return record end end
 XGenAIModule={SendMessageToEntityData=function(id,name,data)
  seen[#seen+1]={id=id,kind=data.kind}
 end}
 local first,other=npc(1,2),npc(2,2);other.pos.x=.9
 entities={first,other};start();sample(1)
 for _=1,2 do
  require_true(MineCome.GameplayCombatHit(run,1,1,1,.1,0,0,1.6,0,1.7,1.6,nil,0,0,0,'2:.125'),'sweep refused')
 end
 require_true(MineCome.GameplayCombatBurn(run,2,1,'1:s1:140:.05'),'burn refused')
 require_true(first.health==85 and other.health==87.5 and #seen==2 and seen[1].id==first.this.id and
  seen[2].id==other.this.id and seen[1].kind==8 and seen[2].kind==8,'sweep or fire triggered extra reactions')
 finish()
 local living=ent_living;ent_living=2
 first,other=npc(1,1),npc(2,2);entities={first,other};seen={}
 start()
 require_true(MineCome.GameplayProjectileTrace(run,1,arrow,1,0,0,1.6,0,3,1.6,'pierce1'),'piercing trace')
 for _=1,2 do
  require_true(MineCome.GameplayProjectileImpact(run,2,arrow,1,0,0,'pierce1','1:0.1;2:0.2'),'piercing impact')
 end
 require_true(first.health==90 and other.health==80 and #seen==2 and seen[1].id==first.this.id and
  seen[2].id==other.this.id and seen[1].kind==7 and seen[2].kind==7,'piercing duplicated or lost a reaction')
 finish()
 -- Creative opt-out begins quiet, changes only on a newer validated mode,
 -- and never erases the damage or renews the native session lease.
 local unit=npc(1,2);entities={unit}
 require_true(not MineCome.GameplayCombatBegin(run,10000,16,8,1),'invalid mode policy admitted')
 require_true(MineCome.GameplayCombatBegin(run,10000,16,8,true),'no creative aggression begin')
 local mode_calls=0
 table.MakeFromType=function(_,v)return v end
 XGenAIModule={SendMessageToEntityData=function(_,tag,data)
  require_true(tag=='switch:stimulus:hit' and data.kind==4,'empty hand must report unarmed')
  mode_calls=mode_calls+1
 end}
 sample(1);hit(1)
 require_true(unit.health==90 and mode_calls==0 and unit.upright,'unverified mode provoked a response')
 require_true(MineCome.GameplayCombatMode(run,1,true) and not MineCome.GameplayCombatMode(run,1,false),'mode replay')
 sample(2);hit(2,1,2)
 require_true(unit.health==80 and mode_calls==0,'creative opt-out changed health or sent an event')
 require_true(not MineCome.GameplayCombatMode(run,2,0) and not MineCome.GameplayCombatMode('other',2,false),'untrusted mode')
 require_true(MineCome.GameplayCombatMode(run,2,false),'survival switch')
 sample(3)
 require_true(MineCome.GameplayCombatHit(run,3,1,3,.1,0,0,1.6,0,1.7,1.6,'punch'),'survival punch')
 require_true(unit.health==70 and mode_calls==1,'survival did not resume reaction')
 require_true(MineCome.GameplayCombatMode(run,3,true),'creative switch')
 sample(4);hit(4,1,4)
 require_true(mode_calls==1 and unit.health==60,'creative transition caused a second report')
 finish()
 enum_crime_attackKind=old_attack
 ent_living=living;table.MakeFromType=make;XGenAIModule=ai
end
-- Only confirmed impacts can admit the guest's later fire damage. No native
-- ignition, timer-driven native hits, aim refresh or additional ray is used.
do
 local burn=MineCome.GameplayCombatBurn
 local flame='a'..arrow
 local function row(id,source,remaining,result,hp,left)
  return '{"token":'..id..',"source":"'..source..'","remaining":'..remaining..',"result":"'..result..'","before":'..(hp or 'null')..',"after":'..(left or 'null')..'}'
 end
 local function check(seq,source,packed,rows)
  local prior=#logs
  require_true(burn(run,seq,source,packed) and #logs==prior+1,'fire tick rejected or receipt missing: '..packed)
  local line=logs[#logs]
  require_true(line:find('"event":"burn","result":"applied"',1,true) and line:find(',"seq":'..seq..',"rows":['..rows..']}',1,true) and #line<4000,'unexpected burn receipt: '..line)
  return line
 end
 local function setup(n)
  a=npc(1,2);entities={a}
  for i=2,n or 1 do entities[i]=npc(i,2);entities[i].pos.x=i*.1 end
  clock=clock+3;require_true(MineCome.GameplayCombatBegin(run,30000,16,8),'fire session failed')
  before=damage_calls;sample(1)
 end
 local function sweep()
  return MineCome.GameplayCombatHit(run,1,1,1,.1,0,0,1.6,0,1.7,1.6,nil,0,0,0,'2:.1;3:.1;4:.1;5:.1;6:.1;7:.1;8:.1')
 end
 setup();require_true(hit(1) and trace(1) and impact(2) and hit(2),'independent sources failed')
 local first='1:s1:140:5E-2'
 local line=check(2,1,first,row(1,'s1',140,'damaged',55,50))
 hit(3);sample(2)
 require_true(burn(run,2,1,first) and logs[#logs]==line and a.health==40,'duplicate burn reapplied or changed hit_ack')
 require_true(not burn(run,2,2,first) and not burn(run,2,1,'1:s1:120:.04') and not burn(run,1,1,first),'changed or older burn replayed')
 check(4,2,first,row(1,'s1',140,'invalid_source'))
 check(5,2,'1:'..flame..':80:.05',row(1,flame,80,'damaged',40,35))
 check(6,2,'1:s1:100:.01',row(1,'s1',100,'damaged',35,34))
 check(7,2,'1:s1:120:.01',row(1,'s1',120,'invalid_source'))
 check(8,2,'1:s2:140:.02',row(1,'s2',140,'damaged',34,32))
 require_true(damage_calls==before+8,'overlapping sources interfered');finish()
 require_true(not next(MineCome._gameplay_combat.last.burns) and not MineCome._gameplay_combat.last.burn_last,'fire references retained at cleanup')
 -- Validate the full packet before spending a good prefix, including the
 -- same actor repeated with another source, malformed numbers and TTL caps.
 setup();hit(1)
 for _,bad in ipairs({'',false,';','0:s1:20:.01','02:s1:20:.01','2:s0:20:.01','2:s01:20:.01','2:s10000001:20:.01','2:s1a:20:.01',
   '2:a123:20:.01','2:a'..arrow:upper()..':20:.01','2:'..flame..':100:.01','2:s1:0:.01','2:s1:21:.01','2:s1:160:.01',
   '2:s1:020:.01','2:s1:20:0','2:s1:20:-.001','2:s1:20:0.05001','2:s1:20:1e999','2:s1:20:nan','2:s1:20:0x1',
   '1:s2:120:.01','2:s1:20:.01;','2:s1:20:.01;3:s1:20:.01;4:s1:20:.01;5:s1:20:.01;6:s1:20:.01;7:s1:20:.01;8:s1:20:.01;9:s1:20:.01',string.rep('2',769)})do
  require_true(not burn(run,1,1,bad and first..';'..bad or bad),'malformed fire packet admitted: '..tostring(bad))
 end
 require_true(not burn(run,0,1,first) and not burn(run,10000001,1,first) and not burn(run,1,0,first) and not burn(run,1,1,first,nil),'invalid burn identity/arity admitted')
 require_true(damage_calls==before+1 and a.health==90,'malformed suffix spent valid burn prefix')
 check(1,1,first,row(1,'s1',140,'damaged',90,85));finish()
 -- Ordered full sweep, with independent failures and no dependency on the
 -- player's view. A damaged sibling must not authorize a blocked sibling.
 setup(8);entities[5].dead=true
 require_true(sweep(),'could not prepare eight targets')
 local rows,packed={},{}
 entities[4]=npc(4,2)
 for i=8,1,-1 do
  local outcome=i==5 and 'invalid_source' or i==4 and 'target_changed' or 'damaged'
  rows[#rows+1]=outcome=='damaged' and row(i,'s1',100,outcome,90,85) or row(i,'s1',100,outcome)
  packed[#packed+1]=i..':s1:100:.05'
 end
 local saved_view=MineCome.GameplayMovementCombatView
 MineCome.GameplayMovementCombatView=function()error('burn used combat aim')end
 on_ray=function()error('burn recast contact')end
 check(1,1,table.concat(packed,';'),table.concat(rows,','))
 require_true(damage_calls==before+13 and entities[4].health==100,'partial sweep burn count')
 on_ray=nil;MineCome.GameplayMovementCombatView=saved_view;finish()
 -- Enforce the seven- and four-tick budgets without renewing the source.
 for _,cause in ipairs({'s1',flame})do
  setup();if cause=='s1'then hit(1)else trace(1);impact(2)end
  local hp=a.health;local seq=0
  for remaining=cause=='s1' and 140 or 80,20,-20 do
   seq=seq+1;clock=clock+1;sample(seq+1)
   local one='1:'..cause..':'..remaining..':.01'
   check(2*seq,seq+1,one,row(1,cause,remaining,'damaged',hp,hp-1));hp=hp-1
   check(2*seq+1,seq+1,one,row(1,cause,remaining,'invalid_source'))
  end
  require_true(damage_calls==before+seq+1 and not next(MineCome._gameplay_combat.active.burns),'fire count not bounded');finish()
 end
 setup();hit(1);clock=clock+.301
 check(1,1,first,row(1,'s1',140,'stale_target'))
 sample(2);check(2,2,first,row(1,'s1',140,'invalid_source'))
 check(3,33,'1:s1:120:.05;7:s1:20:.05',row(1,'s1',120,'stale_target')..','..row(7,'s1',20,'stale_target'))
 check(4,2,'1:s1:120:.05',row(1,'s1',120,'invalid_source'))
 require_true(damage_calls==before+1,'stale ticks revived');finish()
 setup();hit(1)
 for i=2,16 do clock=clock+1;sample(i)end
 check(1,16,first,row(1,'s1',140,'invalid_source'))
 require_true(not next(MineCome._gameplay_combat.active.burns),'expired contact retained');finish()
 setup();for seq=1,65 do hit(seq,1,1,.001)end
 require_true(#MineCome._gameplay_combat.active.burns==64,'burn retention unbounded')
 check(1,1,first,row(1,'s1',140,'invalid_source'));finish()
 -- The same token at a recycled handle, a changed owner or an expired
 -- sample at the final lookup cannot authorize a write, even after recovery.
 for _,fault in ipairs({'replacement','owner','dead','lock','stale','changed_soul'})do
  setup();hit(1)
  if fault=='stale'then clock=clock+.29 end
  local reads,resolve,soul=0,System.GetEntity,a.soul
  System.GetEntity=function(id)
   reads=reads+1
   if reads==2 then
    if fault=='replacement'then entities[1]=npc(1,2)
    elseif fault=='owner'then player.this.id='different'
    elseif fault=='dead'then player.dead=true
    elseif fault=='lock'then cvars[lock_names[1]]=4
    elseif fault=='stale'then clock=clock+.02
    elseif fault=='changed_soul'then a.soul=npc(1,2).soul end
   end
   return resolve(id)
  end
  check(1,1,first,row(1,'s1',140,fault=='stale' and 'stale_target' or 'target_changed'))
  System.GetEntity=resolve;entities[1]=a;player.this.id=saved_wuid;player.dead=false;cvars[lock_names[1]]=0;a.soul=soul
  sample(2);check(2,2,first,row(1,'s1',140,'invalid_source'))
  require_true(damage_calls==before+1 and a.health==90,'burn fault was retried: '..fault);finish()
 end
 -- False returns, partial native writes, invalid readback and zero damage
 -- spend one tick each. Only the original receipt may be replayed.
 for _,fault in ipairs({'throw','false','bad_hp','blocked'})do
  setup();hit(1);local original=a.soul.DealDamage
  function a.soul:DealDamage(...)
   if fault=='blocked'then damage_calls=damage_calls+1;return end
   original(self,...)
   if fault=='throw'then error('damage outcome uncertain')elseif fault=='false'then return false else a.health=-1 end
  end
  local left=fault=='blocked' and 90 or 85;if fault=='bad_hp'then left=nil end
  local expected=fault=='blocked' and 'no_damage' or 'damage_unconfirmed'
  line=check(1,1,first,row(1,'s1',140,expected,90,left))
  a.soul.DealDamage=original;a.health=left or 85
  require_true(burn(run,1,1,first) and logs[#logs]==line,'uncertain tick not replayed exactly')
  check(3,1,first,row(1,'s1',140,'invalid_source'))
  require_true(damage_calls==before+2,'uncertain or blocked burn scored again');finish()
 end
 setup(8);sweep()
 local deal=a.soul.DealDamage
 function a.soul:DealDamage(...)deal(self,...);entities[2]=npc(2,2)end
 check(1,1,first..';2:s1:140:.05;3:s1:140:.05',row(1,'s1',140,'damaged',90,85)..','..row(2,'s1',140,'target_changed')..','..row(3,'s1',140,'damaged',90,85))
 require_true(entities[2].health==100 and damage_calls==before+10,'first tick retargeted a later row');finish()
 -- An ambiguous impact, harmless swing or Riptide spin cannot ignite.
 for _,fault in ipairs({'spin','arrow_false','sword_throw','blocked'})do
  setup();local original=a.soul.DealDamage
  if fault=='spin'then
   MineCome.GameplayMovementTakeRiptide=function()return function()return true end end
   require_true(MineCome.GameplayCombatHit(run,1,1,1,.1,0,0,0,0,1.5,0,true) and a.health==90,'spin setup failed')
   MineCome.GameplayMovementTakeRiptide=nil
  elseif fault=='arrow_false'then
   function a.soul:DealDamage(...)original(self,...);return false end
   trace(1);impact(2);require_true(projectile_receipt('projectile_impact','rejected'):match('damage_unconfirmed'),'false arrow accepted')
  elseif fault=='sword_throw'then function a.soul:DealDamage(...)original(self,...);error('unknown sword')end;hit(1)
  else function a.soul:DealDamage()end;hit(1)end
  a.soul.DealDamage=original
  local cause=fault=='arrow_false' and flame or 's1'
  check(1,1,'1:'..cause..':60:.05',row(1,cause,60,'invalid_source'));finish()
 end
end
do
 local writes={}
 MineCome.GameplayMovementCombatReply=function(k,stream,payload)
  writes[#writes+1]={k,stream,payload};return true
 end
 a=npc(1,2);entities={a};start();local prior=#logs;before=damage_calls
 require_true(trace(1) and impact(2) and impact(2),'direct arrow operation failed')
 require_true(#logs==prior and #writes==3 and writes[1][1]==run and writes[1][2]=='projectile' and
  writes[1][3]:match('"event":"projectile_trace"') and writes[1][3]:match('"result":"actor"') and
  writes[2][3]:match('"event":"projectile_impact"') and writes[2][3]==writes[3][3] and
  damage_calls==before+1 and a.health==75,'direct arrow changed receipt, damage or log')
 MineCome.GameplayMovementCombatReply=function()error('simulated write failure')end
 require_true(impact(2) and logs[#logs]=='[MineComeGameplayCombat] '..writes[2][3] and
  damage_calls==before+1,'arrow fallback lost payload or repeated damage')
 MineCome.GameplayMovementCombatReply=nil;finish()
end
-- Multishot must produce exactly the same ordinary trace payloads in one
-- envelope, with no partial replay and no impact until a later command.
do
 local volley=MineCome.GameplayProjectileVolley
 local prefix='[MineComeGameplayCombat] '
 local left,right,middle=arrow,string.rep('c',32),string.rep('d',32)
 local function row(id,x,y)return{id,y and 2 or 1,x,y or 0,1.6,x,(y or 0)+3,1.6}end
 local l,r,m=row(left,-.5),row(right,.5),row(middle,0)
 local one,two=npc(30,2),npc(31,2);one.pos.x=-1;two.pos.x=1
 entities={two,one};start();local singles={}
 for i,shot in ipairs({l,r,m})do
  require_true(MineCome.GameplayProjectileTrace(run,i,shot[1],shot[2],shot[3],shot[4],shot[5],shot[6],shot[7],shot[8]),'reference trace failed')
  singles[i]=projectile_receipt('projectile_trace',i<3 and 'actor' or 'clear'):sub(#prefix+1)
 end
 finish()
 local expected='{"schema":1,"run":"'..run..'","event":"projectile_volley","seq":1,"replies":['..table.concat(singles,',')..']}'
 local sent,rays,prior={},0
 start();prior=#logs;before=damage_calls
 MineCome.GameplayMovementCombatReply=function(k,stream,text)
  sent[#sent+1]={k,stream,text};return true
 end
 on_ray=function()rays=rays+1;if rays==1 then r[7]=999 end end
 require_true(volley(run,1,l,r,m),'three-arrow dispatch refused');r[7]=3
 require_true(#logs==prior and #sent==1 and sent[1][1]==run and sent[1][2]=='projectile' and sent[1][3]==expected and
    #prefix+#expected<=4000 and rays==3 and damage_calls==before,'partial, malformed or mutating volley')
 require_true(not volley(run,1,l,r,m) and not volley(run,3,l,r) and not trace(3,middle),'partial retry admitted')
 require_true(not volley(run,4,row(middle,0,3),l) and rays==3 and #sent==1 and #logs==prior,'duplicate contact revoked a grant or retraced a row')
 local p=MineCome._gameplay_combat.active
 require_true(p.projectile_ack==3 and p.projectiles[middle].segment==1 and p.projectile_last==nil,'volley leaked a partial continuation')
 MineCome.GameplayMovementCombatReply=nil;on_ray=nil
 require_true(impact(4,right,1,2) and impact(5,left,1,1) and impact(5,left,1,1) and
    one.health==75 and two.health==75 and damage_calls==before+2,'independent actor grants not retained or replayed')
 finish()

 -- All rows must pass before the first ray, including holes hidden by #.
 entities={};start();prior=#logs;p=MineCome._gameplay_combat.active
 rays=0;on_ray=function()rays=rays+1 end
 require_true(not volley(run,1) and not volley(run,1,l) and not volley(run,1,l,nil,m) and not volley(run,1,l,r,nil) and
    not volley(run,1,l,r,m,l) and not volley(run,1,l,l) and not volley(middle,1,l,r),'invalid count, id or owner accepted')
 for _,seq in ipairs({0,.5,0/0,math.huge,9999999})do require_true(not volley(run,seq,l,r,m),'invalid sequence range')end
 for _,bad in ipairs({{1,'bad'},{2,0},{2,1.1},{2,2},{2,10001},{3,0/0},{4,math.huge},{5,-10000000},{6,'0'},
    {7,0},{7,4.01},{8,false},{9,'rocket'},{11,0},{0,0},{1.5,1},{'profile','pierce1'},{'retired',middle}})do
  local changed=row(right,.5);changed[bad[1]]=bad[2]
  require_true(not volley(run,1,l,m,changed),'invalid last row accepted: '..tostring(bad[1]))
 end
 for index=1,8 do
  local hole=row(right,.5);hole[index]=nil
  require_true(not volley(run,1,l,setmetatable(hole,{__index=r})),'missing required field accepted')
 end
 require_true(rays==0 and #logs==prior and p.projectile_ack==0 and next(p.projectiles)==nil,'malformed volley partly dispatched')
 local writes=0
 MineCome.GameplayMovementCombatReply=function()writes=writes+1;error('pipe unavailable')end
 require_true(volley(run,1,l,r) and rays==2 and writes==1 and #logs==prior+1 and #logs[#logs]<=4000,'log fallback retried or split')
 require_true(logs[#logs]:match('^%[MineComeGameplayCombat%] {"schema":1,"run":"'..run..'","event":"projectile_volley","seq":1,"replies":%[')
   and logs[#logs]:match('"seq":1,"projectile":"'..left..'".-"result":"clear".-"seq":2,"projectile":"'..right..'"'),'fallback rows missing or unordered')
 MineCome.GameplayMovementCombatReply=nil
 require_true(not volley(run,3,row(left,-.5,3),row(right,.5,3.04)) and rays==2 and p.projectile_ack==2,'discontinuous continuation swept an arrow')
 local saved=MineCome.GameplayMovementCombatView
 MineCome.GameplayMovementCombatView=function()error('continuation queried aim')end
 on_ray=function()rays=rays+1;ray_hits=rays==3 and {{dist=1,pos={x=-.5,y=4,z=1.6},normal={x=0,y=-1,z=0}}} or {} end
 require_true(volley(run,9999999,row(left,-.5,3),row(right,.5,3)) and rays==4 and p.projectile_ack==10000000 and
   logs[#logs]:match('"result":"scenery".-"seq":9999999.-"result":"clear".-"seq":10000000') and p.projectiles[left].done and
   p.projectiles[right].segment==2,'scenery and clear rows were not independent')
 MineCome.GameplayMovementCombatView=saved;on_ray=nil;ray_hits={};finish()

 -- A legitimate clear flight may exhaust its 64 m before its sibling.
 start();p=MineCome._gameplay_combat.active;rays=0;on_ray=function()rays=rays+1 end
 for i=1,17 do
  require_true(volley(run,i*2-1,{left,i,0,(i-1)*4,1.6,0,i*4,1.6},{right,i,0,(i-1)*3,1.6,0,i*3,1.6}),'distance boundary lost volley')
 end
 require_true(rays==33 and p.projectiles[left].done and p.projectiles[right].segment==17 and
   logs[#logs]:match('"reason":"trajectory_changed".-"result":"clear"'),'distance boundary affected wrong flight')
 on_ray=nil;finish()

 -- Reject a profiled continuation without retiring the original flight.
 start();p=MineCome._gameplay_combat.active
 require_true(MineCome.GameplayProjectileTrace(run,1,left,1,0,0,1.6,0,1.6,1.6,'rocket'),'rocket launch failed')
 local grant=p.rockets[left];prior=#logs;rays=0;on_ray=function()rays=rays+1 end
 require_true(grant and not volley(run,2,r,row(left,0,1.6)) and #logs==prior and rays==0 and
   p.rockets[left]==grant and p.projectile_ack==1,'volley stole a profiled trajectory')
 local backward=row(middle,0);backward[7]=-3
 require_true(volley(run,2,r,backward) and rays==1 and logs[#logs]:match('"result":"clear".-"result":"rejected".-"reason":"launch_changed"'),
    'volley bypassed independent launch checks')
 on_ray=nil;finish()
 -- An unknown native result stays a refusal, never a fabricated clear ray.
 start();prior=#logs;before=damage_calls;rays=0
 on_ray=function()rays=rays+1;ray_hits=rays==1 and {{dist=1}} or {} end
 require_true(volley(run,1,l,r) and rays==2 and #logs==prior+1 and
    logs[#logs]:match('"result":"rejected".-"reason":"scenery_unknown".-"result":"clear"'),'native uncertainty leaked across rows')
 on_ray=nil;ray_hits={};finish()
 -- An interrupted group must leave neither an individual receipt nor an
 -- actionable grant. A fresh session must immediately support normal traces.
 entities={one,two};start();prior=#logs;rays=0;p=MineCome._gameplay_combat.active
 on_ray=function()rays=rays+1;if rays==2 then clock=clock+3 end end
 require_true(not volley(run,1,l,r,m) and rays==2 and #logs==prior+1 and logs[#logs]:match('"event":"terminal"') and
    not next(p.projectiles) and not next(timers) and not impact(4,left) and damage_calls==before,'partial volley survived lease loss')
 on_ray=nil;restored()
 -- A failed fallback must revoke every newly issued damage grant.
 start();p=MineCome._gameplay_combat.active;prior=#logs
 local log=System.LogAlways;writes=0
 System.LogAlways=function(text)
  if text:match('"event":"projectile_volley"')then writes=writes+1;return false end
  return log(text)
 end
 require_true(not volley(run,1,l,r) and writes==1 and #logs==prior+1 and logs[#logs]:match('"result":"log_failed"') and
   not next(p.projectiles) and not next(timers) and not impact(3,right,1,2) and damage_calls==before,'lost publication retained grants or retried')
 System.LogAlways=log;restored();entities={};start();require_true(trace(1),'normal trace lost after interrupted volley')
 projectile_receipt('projectile_trace','clear');finish()
end

a=npc(1,2);entities={a};start();before=damage_calls
local projectile_rays=0;on_ray=function()projectile_rays=projectile_rays+1 end
require_true(trace(1),'arrow actor trace failed');projectile_receipt('projectile_trace','actor')
require_true(trace(1) and projectile_rays==1,'duplicate trace was executed again')
require_true(not trace(1,nil,1,0,2.5) and projectile_rays==1,'changed duplicate trace admitted');on_ray=nil
require_true(a.health==100 and damage_calls==before,'trace changed NPC health')
require_true(logs[#logs]:match('"actor_token":1') and math.abs(MineCome._gameplay_combat.active.projectiles[arrow].collision.point.y-1.4)<.000001,'vanilla arrow margin on real actor contact missing')
require_true(impact(2),'arrow impact failed');projectile_receipt('projectile_impact','damaged')
require_true(a.health==75 and damage_calls==before+1,'vanilla damage fraction not applied')
require_true(impact(2) and a.health==75 and damage_calls==before+1,'duplicate impact reapplied')
require_true(not impact(2,nil,nil,nil,.5),'changed duplicate impact admitted')
require_true(impact(3),'finished-arrow rejection absent');projectile_receipt('projectile_impact','rejected');require_true(a.health==75,'same arrow damaged twice')
finish()
-- Launch anchored once; aiming elsewhere later cannot redirect the real arrow.
a=npc(1,5);entities={a};start();require_true(trace(1,nil,1,0,3),'initial clear arrow trace failed');projectile_receipt('projectile_trace','clear')
local view_get=MineCome.GameplayMovementCombatView
MineCome.GameplayMovementCombatView=function()error('continuation must not query current eye')end
require_true(trace(2,nil,2,3,6),'continuation used current view');projectile_receipt('projectile_trace','actor')
require_true(impact(3,nil,2),'distant arrow impact failed');require_true(a.health==75,'distant trajectory damage absent')
MineCome.GameplayMovementCombatView=view_get;finish()
-- Actual rectangle contact wins over the square proxy and nearer scenery wins
-- over that real contact; native output order is not assumed sorted.
a=npc(1,2);function a:GetWorldBBox()return{x=-.6,y=1.7,z=0},{x=.6,y=2.3,z=1.8}end
entities={a};start();ray_hits={{dist=2.5,pos={x=0,y=2.5,z=1.6},normal={x=0,y=-1,z=0}},{dist=1,pos={x=0,y=1,z=1.6},normal={x=0,y=-1,z=0}}}
require_true(trace(1),'scenery trace failed');projectile_receipt('projectile_trace','scenery')
require_true(logs[#logs]:match('"contact":{"x":0,"y":1,"z":1.6}') and a.health==100,'nearest scenery was not selected')
ray_hits={};require_true(impact(2),'scenery-impact refusal absent');projectile_receipt('projectile_impact','rejected');require_true(a.health==100,'scenery arrow damaged actor');finish()
-- Match vanilla ProjectileUtil's0.3f entity margin, including impact recheck.
-- A ray just outside the expanded top must miss; nearby scenery is never inflated.
for _,height in ipairs({2.099,2.101})do
 a=npc(1,2);entities={a};start()
 require_true(MineCome.GameplayProjectileTrace(run,1,arrow,1,0,0,height,0,3,height),'grazing arrow trace failed')
 if height<2.1 then
  projectile_receipt('projectile_trace','actor');require_true(impact(2),'grazing impact failed')
  projectile_receipt('projectile_impact','damaged');require_true(a.health==75,'vanilla margin omitted from impact recheck')
 else projectile_receipt('projectile_trace','clear');require_true(a.health==100,'outside vanilla margin hit actor')end
 finish()
end
a=npc(1,2);entities={a};start();ray_hits={{dist=1,pos={x=0,y=1,z=2.099},normal={x=0,y=-1,z=0}}}
MineCome.GameplayProjectileTrace(run,1,arrow,1,0,0,2.099,0,3,2.099)
require_true(projectile_receipt('projectile_trace','scenery'):match('"contact":{"x":0,"y":1,"z":2.099}'),'scenery moved by actor margin')
require_true(a.health==100,'grazing arrow crossed scenery');ray_hits={};finish()
-- A new obstruction appearing before acknowledgement blocks native damage.
a=npc(1,2);entities={a};start();trace(1);ray_hits={{dist=1,pos={x=0,y=1,z=1.6},normal={x=0,y=-1,z=0}}};impact(2)
require_true(projectile_receipt('projectile_impact','rejected'):match('"reason":"occluded"') and a.health==100,'impact skipped fresh scenery check');ray_hits={};finish()
-- Malformed ray output, stale collision, reused actor and changed shooter refuse.
for _,fault in ipairs({'normal','point','overflow'})do
 a=npc(1,2);entities={a};start();ray_hits={{dist=1,pos={x=0,y=1,z=1.6},normal={x=0,y=-1,z=0}}}
 if fault=='normal'then ray_hits[1].normal.y=2 elseif fault=='point'then ray_hits[1].pos.x=1 else for i=2,16 do ray_hits[i]=ray_hits[1]end end
 trace(1);require_true(projectile_receipt('projectile_trace','rejected'):match('scenery_unknown'),'invalid native trace admitted');ray_hits={};finish()
end
a=npc(1,2);entities={a};start();trace(1);clock=clock+.301;impact(2)
require_true(projectile_receipt('projectile_impact','rejected'):match('stale_impact') and a.health==100,'stale impact admitted');finish()
a=npc(1,2);entities={a};start();trace(1);a.soul.GetId=function()return 999999 end;impact(2)
require_true(projectile_receipt('projectile_impact','rejected'):match('target_changed') and a.health==100,'replaced actor generation damaged');finish()
for _,phase in ipairs({'before_impact','during_ray'})do
 a=npc(1,2);entities={a};start();trace(1);local replacement=npc(1,2)
 if phase=='before_impact'then entities={replacement}else on_ray=function()entities={replacement}end end
 impact(2);on_ray=nil
 require_true(projectile_receipt('projectile_impact','rejected'):match('target_changed') and a.health==100 and replacement.health==100,'stale native handle damaged an actor')
 finish()
end
a=npc(1,2);entities={a};start();trace(1);before=damage_calls;saved_wuid=player.this.id
on_ray=function()player.this.id='replacement-wuid'end;ok,why=impact(2);on_ray=nil
require_true(not ok and why=='player_changed' and damage_calls==before,'impact changed shooter attribution');player.this.id=saved_wuid;restored()
-- Unknown setter outcomes are consumed exactly once, even under a new request.
a=npc(1,2);entities={a};start();trace(1)
function a.soul:DealDamage(_,amount)damage_calls=damage_calls+1;a.health=a.health-amount;error('setter changed then failed')end
before=damage_calls;impact(2);require_true(projectile_receipt('projectile_impact','rejected'):match('damage_unconfirmed'),'unknown projectile setter success claimed')
impact(2);impact(3);require_true(a.health==75 and damage_calls==before+1,'unknown arrow impact retried');finish()
-- A real Elytra bow adds motion after spread. Check launch in the
-- shooter's frame, then sweep the full world displacement (including drift).
do
 local previous=MineCome.GameplayMovementCombatView
 local function glide()
  local v=previous();v.glide_eye={x=0,y=1.5,z=1.6};v.previous_glide_eye={x=0,y=.8,z=1.6};v.glide_stride=true
  return v
 end
 local function send(y,dx,dy,mx,my,mz)
  return MineCome.GameplayProjectileTrace(run,1,arrow,1,0,y,1.5,dx,y+dy,1.5,'glide',mx,my,mz)
 end
 entities={};ray_hits={};start();send(0,0,4.5,0,1.5,0)
 require_true(projectile_receipt('projectile_trace','rejected'):match('launch_changed'),'glide without current glide pose')
 finish();MineCome.GameplayMovementCombatView=glide;start();send(.8,1.5,4,1.5,1,0)
 projectile_receipt('projectile_trace','clear')
 require_true(math.abs(last_ray.x-1.5)<.001 and math.abs(last_ray.y-4)<.001,'inherited motion omitted from native ray')
 MineCome.GameplayMovementCombatView=previous
 MineCome.GameplayProjectileTrace(run,2,arrow,2,1.5,4.8,1.5,3,8.8,1.45,'glide')
 projectile_receipt('projectile_trace','clear');finish()
 MineCome.GameplayMovementCombatView=glide
 start();send(2.2,0,3.7,0,.7,0)
 projectile_receipt('projectile_trace','clear');finish()
 MineCome.GameplayMovementCombatView=function()local v=glide();v.glide_stride=false;return v end
 start();send(2.2,0,3.7,0,.7,0)
 projectile_receipt('projectile_trace','rejected');finish()
 MineCome.GameplayMovementCombatView=glide
 for _,bad in ipairs({
  {1.5,0,4.6,0,1.4,0},{1.5,0,4.5,0,1.5},{1.5,0,7.2,0,4.2,0},
  {1.5,0,5,0,4.1,0},{1.5,0,4.5,1.5,1.5,0},{2.9,0,3.7,0,.7,0},{3,0,4.5,0,1.5,0}})do
  start();send(unpack(bad));projectile_receipt('projectile_trace','rejected');finish()
 end
 local target=npc(76,6);entities={target};start();send(1.5,0,4.5,0,1.5,0)
 projectile_receipt('projectile_trace','actor')
 MineCome.GameplayProjectileImpact(run,2,arrow,1,1,.25,'glide')
 projectile_receipt('projectile_impact','damaged');require_true(target.health==75,'boosted shot failed to apply once')
 MineCome.GameplayProjectileImpact(run,3,arrow,1,1,.25,'glide')
 projectile_receipt('projectile_impact','rejected');require_true(target.health==75,'boosted damage repeated')
 finish();MineCome.GameplayMovementCombatView=previous
end
-- Bad initial eye, discontinuity, too long segment and expired trajectory stop.
entities={};start();trace(1,nil,1,1,3);require_true(projectile_receipt('projectile_trace','rejected'):match('launch_changed'),'remote arrow spawn admitted');finish()
entities={};start();trace(1,nil,1,0,3);trace(2,nil,2,3.1,6);require_true(projectile_receipt('projectile_trace','rejected'):match('trajectory_changed'),'discontinuous arrow admitted');finish()
entities={};start();trace(1,nil,1,0,5);require_true(projectile_receipt('projectile_trace','rejected'):match('invalid_segment'),'oversized arrow segment admitted');finish()
entities={};start();for segment=1,21 do trace(segment,nil,segment,(segment-1)*3,segment*3);projectile_receipt('projectile_trace','clear')end
trace(22,nil,22,63,66);require_true(projectile_receipt('projectile_trace','rejected'):match('trajectory_changed'),'cumulative arrow path exceeded64m');finish()
entities={};clock=clock+3;require_true(MineCome.GameplayCombatBegin(run,20000,16,8),'long session begin');trace(1,nil,1,0,1)
for step=1,11 do clock=clock+1;sample(step)end
trace(2,nil,2,1,2);require_true(projectile_receipt('projectile_trace','rejected'):match('trajectory_changed'),'expired arrow trajectory admitted');finish()
entities={};start();require_true(not MineCome.GameplayProjectileTrace(run,1,'not-uuid',1,0,0,1.6,0,3,1.6),'malformed arrow identity admitted')
require_true(MineCome.GameplayProjectileTrace(run,1,arrow,1,0/0,0,1.6,0,3,1.6),'malformed vector lacked bounded refusal');projectile_receipt('projectile_trace','rejected');finish()
-- Minecraft stopped the previous flights locally (for example, on a
-- target block). Release them without relaxing the 16-live-flight bound.
do
 local function uuid(i)return string.format('%032x',i)end
 local function launch(seq,batch,segment)
  return MineCome.GameplayProjectileTrace(run,seq,uuid(seq),segment or 1,0,0,1.6,0,1.5,1.6,'throw',nil,nil,nil,batch)
 end
 entities={};start()
 local packed=''
 for i=1,16 do require_true(launch(i),'shot admission failed');packed=packed..uuid(i)end
 require_true(launch(17,packed),'retirement batch failed');projectile_receipt('projectile_trace','clear')
 require_true(launch(17,packed) and not launch(17,uuid(1)),'changed retirement replay accepted')
 for i=18,45 do require_true(launch(i,uuid(i-1)),'sequential wall shots failed');projectile_receipt('projectile_trace','clear')end
 for i=1,44 do require_true(MineCome._gameplay_combat.active.projectiles[uuid(i)].done,'finished shot remained active')end
 require_true(trace(46,uuid(1),2,1.5,3),'old trajectory receipt missing')
 require_true(projectile_receipt('projectile_trace','rejected'):match('projectile_finished'),'retired flight reused')
 finish()
 entities={};start();launch(1)
 local malformed={'',uuid(1)..uuid(1),uuid(1)..uuid(89),uuid(1)..'!',string.rep('a',544),false}
 for i,batch in ipairs(malformed)do
  launch(i+1,batch);require_true(projectile_receipt('projectile_trace','rejected'):match('invalid_retirement'),'bad batch accepted')
  require_true(not MineCome._gameplay_combat.active.projectiles[uuid(1)].done,'partially retired a rejected batch')
 end
 launch(8,uuid(1),2);projectile_receipt('projectile_trace','rejected')
 require_true(not MineCome._gameplay_combat.active.projectiles[uuid(1)].done,'continuation retired another flight')
 finish()
 a=npc(1,2);entities={a};start();local calls=damage_calls
 trace(1);projectile_receipt('projectile_trace','actor')
 launch(2,arrow);projectile_receipt('projectile_trace','actor')
 impact(3);projectile_receipt('projectile_impact','rejected')
 require_true(damage_calls==calls and a.health==100,'retired actor grant dealt damage')
 finish()
end
-- At most16 active flights; terminal arrows cannot reuse their UUID to launch.
entities={};start();for i=1,16 do require_true(trace(i,string.format('%032x',i),1,0,1),'bounded arrow admission failed')end
trace(17,string.format('%032x',17),1,0,1);require_true(projectile_receipt('projectile_trace','rejected'):match('projectile_capacity'),'active projectile bound ignored');finish()
require_true(next(MineCome._gameplay_combat.last.projectiles)==nil and MineCome._gameplay_combat.last.projectile_last==nil,'projectile refs retained after cleanup')
do
 -- Independently replay ProjectileEntity.setVelocity from pitch, including
 -- the unchanged horizontal term rather than rotating the whole ray.
 local function launch(pitch,speed,offset)
  local h,z=math.cos(math.rad(pitch)),-math.sin(math.rad(pitch+offset))
  local scale=speed/math.sqrt(h*h+z*z)
  return h*scale,z*scale
 end
 local function first(profile,x,y,z,...)
  return MineCome.GameplayProjectileTrace(run,1,arrow,1,0,0,1.6,x,y,1.6+z,profile,...)
 end
 local function refused(reason)
  require_true(projectile_receipt('projectile_trace','rejected'):find('"reason":"'..reason..'"',1,true),'wrong throw rejection')
 end
 local function invalid(reason,...)
  entities={};start();last_ray=nil
  require_true(first(...),'missing launch refusal');refused(reason)
  require_true(last_ray==nil,'invalid launch performed a native ray');finish()
 end
 local py,pz=launch(0,.5,-20)
 for _,case in ipairs({{'throw',1.5,0},{'potion',.5,-20},{'experience',.7,-20}})do
  local profile,speed,offset=case[1],case[2],case[3]
  local y,z=launch(0,speed,offset)
  -- A native contact is returned to the vanilla thrown entity. It must not
  -- retain a collision for GameplayProjectileImpact or use a live flight slot.
  a=npc(1,.9);entities={a};start();before=damage_calls
  local rays=0;on_ray=function()rays=rays+1 end
  require_true(first(profile,0,y,z),'throw failed');local receipt=projectile_receipt('projectile_trace','actor')
  require_true(receipt:find('"actor_token":1',1,true) and not receipt:find('"profile"',1,true),'throw actor receipt changed')
  local closed=MineCome._gameplay_combat.active.projectiles[arrow]
  require_true(closed.done and not closed.collision,'throw retained a weapon grant')
  require_true(first(profile,0,y,z) and logs[#logs]==receipt and rays==1,'duplicate retraced an actor')
  require_true(not first(nil,0,y,z) and not first('other',0,y,z),'throw duplicate changed profile')
  require_true(impact(2),'missing throw-impact refusal')
  require_true(projectile_receipt('projectile_impact','rejected'):match('trace_only'),'throw granted weapon impact')
  require_true(impact(2) and trace(3),'terminal throw replay failed');refused('projectile_finished')
  require_true(a.health==100 and damage_calls==before and rays==1,'throw caused a native hit');on_ray=nil;finish()
  invalid('launch_changed',profile,0,y*1.05,z*1.05)
  invalid('launch_changed',profile,0,y*.95,z*.95)
  if offset~=0 then
   invalid('launch_changed',profile,0,speed,0) -- dry, unlobbed camera direction
   for _,pitch in ipairs({-70,70})do
    local h=math.cos(math.rad(pitch))
    MineCome.GameplayMovementCombatView=function()
     local view=view_get();view.direction={x=h*.6,y=h*.8,z=-math.sin(math.rad(pitch))};return view
    end
    local forward,up=launch(pitch,speed,offset)
    entities={};start();first(profile,.6*forward,.8*forward,up);projectile_receipt('projectile_trace','clear');finish()
    -- A naive 20-degree camera rotation diverges at steep pitch.
    local wrong_h,wrong_z=launch(pitch+offset,speed,0)
    invalid('launch_changed',profile,.6*wrong_h,.8*wrong_h,wrong_z)
   end
   MineCome.GameplayMovementCombatView=view_get
  end
 end
 -- The lob angle cannot relax the existing arrow or ordinary throw gate.
 invalid('launch_changed',nil,0,py,pz)
 invalid('launch_changed','throw',0,py*3,pz*3)
 for _,dot in ipairs({.969,.971})do
  local result=dot<.97 and 'rejected' or 'clear'
  for _,profile in ipairs({false,'throw','potion','experience'})do
   local speed=profile=='potion' and .5 or profile=='experience' and .7 or 1.5
   local forward,z=launch(0,speed,(profile=='potion' or profile=='experience')and -20 or 0)
   entities={};start();first(profile or nil,speed*math.sqrt(1-dot*dot),forward*dot,z*dot)
   projectile_receipt('projectile_trace',result);finish()
  end
 end
 for _,bad in ipairs({'','Potion','arrow','throw ',false,12})do invalid('invalid_profile',bad,0,1.5,0)end
 entities={};start();first('throw',.015,1.52,-.01);projectile_receipt('projectile_trace','clear');finish()
 -- Motion is only a launch correction. Both the measured ray and continued
 -- endpoint use the true displaced segment, even at the joint motion limits.
 local mx,my,mz=.24,.32,-.65
 local x,y,z=mx,py+my,pz+mz
 entities={};start();first('potion',x,y,z,mx,my,mz);projectile_receipt('projectile_trace','clear')
 require_true(math.abs(last_ray.x-x)+math.abs(last_ray.y-y)+math.abs(last_ray.z-z)<1e-8,'motion subtracted from physical ray')
 require_true(first('potion',x,y,z,mx,my,mz) and not first('potion',x,y,z,mx,my,mz+.01),'changed motion duplicate')
 MineCome.GameplayMovementCombatView=function()error('continued throw resampled launch')end
 MineCome.GameplayProjectileTrace(run,2,arrow,2,x,y,1.6+z,x,y+.4,1.6+z-.05,'potion')
 projectile_receipt('projectile_trace','clear');MineCome.GameplayMovementCombatView=view_get;finish()
 local half=math.sqrt(x*x+y*y+z*z)*.5
 ray_hits={{dist=half,pos={x=x*.5,y=y*.5,z=1.6+z*.5},normal={x=0,y=-1,z=0}}}
 start();first('potion',x,y,z,mx,my,mz);projectile_receipt('projectile_trace','scenery');ray_hits={};finish()
 invalid('launch_changed','potion',x,y,z) -- missing inherited motion
 invalid('invalid_motion',nil,0,1.5,0,0,0,0)
 invalid('invalid_motion','throw',0,1.5,0,.3,.3,0)
 invalid('invalid_motion','throw',0,1.5,0,0,0,.6501)
 invalid('invalid_motion','throw',0,1.5,0,0,0,-.6501)
 invalid('invalid_motion','throw',0,1.5,0,0,0/0,0)
 invalid('invalid_motion','throw',0,1.5,0,0,0)
 invalid('invalid_motion','throw',0,1.5,0,nil,0,0)
 entities={};start();first('throw',0,1.5,0,0,nil,0);refused('invalid_motion')
 require_true(not first('throw',0,1.5,0,0,nil,.01),'changed duplicate hidden after absent field')
 trace(2);refused('projectile_finished');finish()
 for _,case in ipairs({{'throw','experience'},{'throw',nil},{nil,'throw'}})do
  entities={};start();first(case[1],0,1.5,0);projectile_receipt('projectile_trace','clear')
  require_true(not first(case[2],0,1.5,0),'duplicate gained or dropped a profile')
  MineCome.GameplayProjectileTrace(run,2,arrow,2,0,1.5,1.6,0,3,1.6,case[2]);refused('profile_changed');finish()
 end
 entities={};start();first('throw',0,1.5,0)
 MineCome.GameplayProjectileTrace(run,2,arrow,2,0,1.5,1.6,0,3,1.6,'throw',0,0,0);refused('invalid_motion');finish()
 a=npc(1,2);entities={a};start();before=damage_calls;trace(1);projectile_receipt('projectile_trace','actor')
 MineCome.GameplayProjectileImpact(run,2,arrow,1,1,.25,nil,0,0,0)
 require_true(projectile_receipt('projectile_impact','rejected'):match('invalid_impact'),'impact accepted launch motion')
 require_true(not impact(2) and impact(3) and damage_calls==before and a.health==100,'malformed impact retried as a weapon');finish()
 entities={};start();MineCome.GameplayProjectileTrace(run,1,arrow,1,0,1,1.6,0,2.5,1.6,'throw');refused('launch_changed');finish()
 entities={};start();on_ray=function()clock=clock+.101 end;first('throw',0,1.5,0);on_ray=nil;refused('trace_expired');finish()
 a=npc(1,.9);entities={a};start();before=damage_calls
 for i=1,20 do
  MineCome.GameplayProjectileTrace(run,i,string.format('%032x',i),1,0,0,1.6,0,1.5,1.6,'throw')
  projectile_receipt('projectile_trace','actor')
 end
 require_true(damage_calls==before and a.health==100,'repeated throws damaged a native actor');finish()
end
-- Piercing keeps vanilla's actor ordering, hit allowance and final discard
-- collision. A successful native trace need not imply a hit in Minecraft.
do
 local function sweep(seq,profile,segment,from,to,...)
  return MineCome.GameplayProjectileTrace(run,seq,arrow,segment or 1,0,from or 0,1.6,0,to or 3,1.6,profile or 'pierce1',...)
 end
 local function apply(seq,packed,profile,segment,...)
  return MineCome.GameplayProjectileImpact(run,seq,arrow,segment or 1,0,0,profile or 'pierce1',packed,...)
 end
 local function receipt(event,result)
  local line=projectile_receipt('projectile_'..event,result)
  require_true(line:find('"event":"projectile_'..event..'","result":"'..result..'"',1,true) and
   line:find('"actor_token":0,"actor":null,"before":null,"after":null',1,true),'wrong top-level piercing receipt')
  require_true((line:find('"contacts":',1,true)~=nil)==(event=='trace' and result~='rejected') and
   (line:find('"outcomes":',1,true)~=nil)==(result=='applied'),'piercing arrays in wrong receipt')
  return line
 end
 local function check_contacts(result,expected)
  local line=receipt('trace',result);local ids={}
  for id in line:gmatch('"actor":{"token":(%d+)')do ids[#ids+1]=id end
  require_true(table.concat(ids,',')==expected,'wrong ordered contacts: '..line)
  if expected==''then require_true(line:find('"contacts":[]',1,true),'empty contacts omitted')end
  return line
 end
 local function wall(y)return {dist=y,pos={x=0,y=y,z=1.6},normal={x=0,y=-1,z=0}}end
 local function flight()return MineCome._gameplay_combat.active.projectiles[arrow]end
 -- A missing, zero, composite or absent-from-ent_all living mask must fail
 -- closed. Ordinary projectiles continue to use the original full mask.
 for _,bit in ipairs({false,0,3,8})do
  ent_living=bit or nil;entities={npc(1,1)};start();last_ray=nil;sweep(1)
  require_true(receipt('trace','rejected'):match('scenery_unknown') and not last_ray,'unknown physics mask passed')
  trace(2);require_true(receipt('trace','rejected'):match('projectile_finished'),'failed piercing launch rearmed');finish()
 end
 ent_living=2
 -- The development build also returns independent NPC colliders when
 -- ent_living has been masked out. Only skip an exact live actor. Preserve
 -- the absolute endpoint even when a wall sits just behind that body.
 do
  local old=Physics.RayWorldIntersection
  ent_all,ent_living=287,8
  local front,rear=npc(1,1),npc(2,2);entities={front,rear}
  local hit,barrier,steps=front,nil,0
  Physics.RayWorldIntersection=function(o,d,_,mask,first,second,out)
   steps=steps+1
   require_true(mask==279 and math.abs(o.y+d.y-3)<1e-6,'recast lost an obstacle class or endpoint')
   local function report(y,entity)
    out[1]=wall(y);out[1].dist=y-o.y;out[1].entity=entity;return 1
   end
   if steps==1 then return report(.75,hit)end
   require_true(o.y<.75+(steps-2) and o.y>=.748+(steps-2),'did not overlap the confirmed prefix')
   if steps==2 then
    require_true(first==front.id and second==player.id,'wrong independent exclusion')
    if barrier then return report(.7501,barrier)end
    return report(1.75,rear)
   end
   require_true(steps==3 and first==rear.id and second==front.id,'did not advance to rear actor')
   return 0
  end
  start();sweep(1);check_contacts('clear','1,2');require_true(steps==3,'solid check did not finish');finish()
  for _,object in ipairs({{id=72},front,npc(1,1)})do
   steps=0;barrier=object;start();sweep(1)
   local blocked=check_contacts('scenery','1')
   require_true(steps==2 and blocked:find('"y":0.7501',1,true),'skipped a wall, repeated body or stale reference')
   finish()
  end
  steps=0;hit=npc(1,1);start();sweep(1);check_contacts('scenery','1')
  require_true(steps==1,'unverified body was excluded');finish()
  Physics.RayWorldIntersection=old;ent_all,ent_living=7,2
 end
 entities={};start();trace(1);require_true(last_mask==ent_all and not projectile_receipt('projectile_trace','clear'):match('contacts'),'ordinary mask or shape changed');finish()
 local first,second,third=npc(4,1),npc(1,2),npc(2,2.8);local dead=npc(3,.8);dead.dead=true
 second.health=500;second.max_health=500;entities={second};start();sample(1)
 entities={second,third,first,dead,first,player,{id=55}};before=damage_calls
 local rays=0;on_ray=function()rays=rays+1 end
 require_true(sweep(1),'piercing launch failed')
 local line=check_contacts('clear','2,1,3')
 require_true(last_mask==5 and math.abs(flight().collision.contacts[1].point.y-.4)<.000001 and
  line:find('"contact":{"x":0,"y":3,"z":1.6}',1,true) and damage_calls==before,'wrong piercing mask, margin or endpoint')
 require_true(sweep(1) and logs[#logs]==line and rays==1 and not sweep(1,'pierce2'),'duplicate piercing trace changed')
 local packed='2:0.25;1:1e-1'
 require_true(apply(2,packed),'piercing impact failed');line=receipt('impact','applied')
 require_true(line:find('"contact":{"x":0,"y":3,"z":1.6},"normal":{"x":0,"y":0,"z":0}',1,true) and
  line:find('"outcomes":[{"actor_token":2,"result":"damaged","reason":"","before":100,"after":75},{"actor_token":1,"result":"damaged","reason":"","before":500,"after":450}]',1,true),'ordered normalized outcomes differ')
 require_true(first.health==75 and second.health==450 and third.health==100 and damage_calls==before+2 and rays==3,'wrong piercing hits or no revalidation')
 require_true(apply(2,packed) and logs[#logs]==line and rays==3 and not apply(2,'2:0.5') and not apply(2,packed,nil,nil,nil),'duplicate impact changed');on_ray=nil
 first.pos.y=3.6;second.pos.y=4;third.pos.y=4.4;entities={first,second,third,npc(5,5)}
 MineCome.GameplayMovementCombatView=function()error('continued piercing used current eye')end
 sweep(3,'pierce1',2,3,6);check_contacts('clear','3');MineCome.GameplayMovementCombatView=view_get
 apply(4,'3:0.5','pierce1',2);receipt('impact','rejected')
 require_true(flight().done and third.health==100 and damage_calls==before+2,'per-flight maximum reset or prior actors hit twice');finish()
 -- At level IV six contacts fit the native log. Equal distances break by
 -- raw ID, five setters are allowed, and a confirmed no-op also spends a hit.
 entities={};for i=8,1,-1 do entities[#entities+1]=npc(i,1.5)end
 entities[6].soul.DealDamage=function()damage_calls=damage_calls+1 end
 start();before=damage_calls;sweep(1,'pierce4');check_contacts('clear','1,2,3,4,5,6')
 for i,row in ipairs(flight().collision.contacts)do require_true(row.actor.raw==i,'unstable piercing tie break')end
 apply(2,'1:0.1;2:0.1;3:0.1;4:0.1;5:0.1','pierce4');line=receipt('impact','applied')
 require_true(damage_calls==before+5 and line:find('"actor_token":3,"result":"no_damage","reason":"","before":100,"after":100',1,true),'no-damage outcome or full batch failed')
 entities={};sweep(3,'pierce4',2,3,6);check_contacts('clear','');finish()
 -- Scenery suppresses every actor at or behind it. A nearer Minecraft
 -- collision can reduce the actual native batch to a strict prefix.
 first,second,third=npc(1,1),npc(2,1.6),npc(3,2.6);entities={third,second,first}
 ray_hits={wall(2.4),wall(2)};start();sweep(1,'pierce2');line=check_contacts('scenery','1,2')
 require_true(line:find('"contact":{"x":0,"y":2,"z":1.6}',1,true) and not flight().done,'wall lost held contacts')
 apply(2,'1:0.25','pierce2');line=receipt('impact','applied')
 require_true(line:find('"contact":{"x":0,"y":3,"z":1.6}',1,true) and flight().done and first.health==75 and second.health==100 and third.health==100,'scenery impact did not close at original endpoint')
 sweep(3,'pierce2',2,3,6);receipt('trace','rejected');finish()
 ray_hits={wall(.2)};start();sweep(1);check_contacts('scenery','');require_true(flight().done,'empty wall held grant');ray_hits={};finish()
 -- Even with unspent allowance a hit actor is excluded from future
 -- segments. A later launch may retire a grant that Minecraft never used.
 first=npc(1,2.9);entities={first};start();sample(1);sweep(1,'pierce3');apply(2,'1:0.1','pierce3')
 entities={};for seq=2,33 do sample(seq)end
 entities={first,npc(2,4.5)};sample(34);sweep(3,'pierce3',2,3,6);check_contacts('clear','3')
 require_true(MineCome.GameplayProjectileTrace(run,4,string.rep('c',32),1,0,0,1.6,0,3,1.6,'pierce2',nil,nil,nil,arrow),'piercing retirement failed')
 check_contacts('clear','2');require_true(flight().done,'abandoned grant still live')
 apply(5,'3:0.1','pierce3',2);receipt('impact','rejected');require_true(entities[2].health==100,'retired grant spent');finish()
 for _,bad in ipairs({'pierce0','pierce5','pierce01','Pierce1','pierce1 '})do
  entities={};start();sweep(1,bad);require_true(receipt('trace','rejected'):match('invalid_profile'),'invalid piercing level admitted');finish()
 end
 start();sweep(1,'pierce1',1,0,3,0,0,0);require_true(receipt('trace','rejected'):match('invalid_motion'),'piercing inherited throw motion');finish()
 start();sweep(1,'pierce1',1,0,-3);require_true(receipt('trace','rejected'):match('launch_changed'),'backward piercing launch admitted');finish()
 start();sweep(1);check_contacts('clear','');sweep(2,'pierce2',2,3,6);require_true(receipt('trace','rejected'):match('profile_changed'),'piercing level changed in flight');finish()
 entities={npc(1,1)};entities[1].GetWorldBBox=nil;start();sweep(1);require_true(receipt('trace','rejected'):match('actors_unknown'),'unreadable living body ignored');finish()
 entities={npc(1,1),npc(2,2),npc(3,2.5)};before=damage_calls
 for _,bad in ipairs({'','1:0','1:-1','1:50.01','1:1e999','1:NaN','1:0.1;','1:0.1;2:0','2:0.1','2:0.1;1:0.1','1:0.1;1:0.1','1:0.1;3:0.1','1:0.1;2:0.1;3:0.1',string.rep('0',513)})do
  start();sweep(1);apply(2,bad);receipt('impact','rejected');apply(3,'1:0.25');receipt('impact','rejected')
  require_true(flight().done and damage_calls==before,'bad batch changed health or preserved a grant');finish()
 end
 for _,fault in ipairs({'stale','level','segment','suffix','motion','token','fraction','plain','skip','ordinary'})do
  start();if fault=='ordinary'then trace(1)else sweep(1)end
  if fault=='stale'then clock=clock+.301;apply(2,'1:0.25')
  elseif fault=='level'then apply(2,'1:0.25','pierce4')
  elseif fault=='segment'then apply(2,'1:0.25','pierce1',2)
  elseif fault=='suffix'then apply(2,'1:0.25',nil,nil,nil,nil,1);require_true(not apply(2,'1:0.25',nil,nil,nil,nil,2),'changed duplicate hidden after suffix holes')
  elseif fault=='motion'then apply(2,'1:0.25',nil,nil,0,0)
  elseif fault=='token'then MineCome.GameplayProjectileImpact(run,2,arrow,1,1,0,'pierce1','1:0.25')
  elseif fault=='fraction'then MineCome.GameplayProjectileImpact(run,2,arrow,1,0,.25,'pierce1','1:0.25')
  elseif fault=='plain'then impact(2)
  elseif fault=='skip'then sweep(2,'pierce1',2,3,6)
  else apply(2,'1:0.25')end
  receipt(fault=='skip' and 'trace' or 'impact','rejected')
  require_true(flight().done and damage_calls==before,'invalid piercing request survived: '..fault);finish()
 end
 -- Walking a few centimetres during the round trip is fine only when
 -- the same actor is still first and the new entry is close to the old one.
 for _,travel in ipairs({.10,.16})do
  first=npc(6,1);entities={first};start();sweep(1);check_contacts('clear','1')
  clock=clock+.09;first.pos.y=first.pos.y+travel
  apply(2,'1:0.25');receipt('impact','applied')
  require_true(first.health==(travel<.15 and 75 or 100),'moving piercing target tolerance differs')
  finish()
 end
 -- A setter can alter a later target or throw after mutating. Never replay
 -- the successful prefix, and never invoke a setter beyond the first failure.
 for _,fault in ipairs({'dead','moved','replacement','during_ray','new_actor','wall','bad_ray','expiry','setter','invalid_health'})do
  first,second,third=npc(1,1),npc(2,2),npc(3,2.8);entities={first,second,third};start();before=damage_calls
  sweep(1,'pierce2');local expected='target_changed';local original=first.soul.DealDamage
  function first.soul:DealDamage(...)
   original(self,...)
   if fault=='dead'then second.dead=true
   elseif fault=='moved'then second.pos.x=.7
   elseif fault=='replacement'then entities[2]=npc(2,2)
   elseif fault=='during_ray'then on_ray=function()entities[2]=npc(2,2)end
   elseif fault=='new_actor'then entities[4]=npc(4,1.3)
   elseif fault=='wall'then ray_hits={wall(1.1)};expected='occluded'
   elseif fault=='bad_ray'then ray_hits={wall(1)};ray_hits[1].normal.y=2;expected='scenery_unknown'
   elseif fault=='expiry'then clock=clock+.301;expected='stale_impact'
   elseif fault=='invalid_health'then
    expected='damage_unconfirmed'
    function second.soul:DealDamage()damage_calls=damage_calls+1;second.health=-1 end
   elseif fault=='setter'then
    expected='damage_unconfirmed'
    function second.soul:DealDamage(_,amount)damage_calls=damage_calls+1;second.health=second.health-amount;error('changed then failed')end
   end
  end
  packed='1:0.25;2:0.25;3:0.25';apply(2,packed,'pierce2');line=receipt('impact','applied');ray_hits={};on_ray=nil
  require_true(line:find('"actor_token":2,"result":"rejected","reason":"'..expected..'"',1,true) and
   line:find('"actor_token":3,"result":"rejected","reason":"prior_rejected","before":null,"after":null',1,true),'incorrect partial failure: '..line)
  require_true(apply(2,packed,'pierce2') and logs[#logs]==line,'partial receipt not replayed')
  apply(3,packed,'pierce2');receipt('impact','rejected')
  if fault=='invalid_health'then require_true(line:find('"reason":"damage_unconfirmed","before":100,"after":null',1,true),'invalid health leaked into receipt')end
  local remaining=fault=='setter' and 75 or fault=='invalid_health' and -1 or 100
  require_true(flight().done and first.health==75 and second.health==remaining and third.health==100 and damage_calls==before+(remaining==100 and 1 or 2),'partial batch replayed or continued: '..fault);finish()
 end
 -- Force collection both while assembling and while holding a long grant.
 entities={};start()
 for seq=1,32 do
  entities={};for i=1,(seq==32 and 6 or 8)do entities[i]=npc(1000+seq*10+i,i+1)end
  sample(seq)
 end
 local group={};for i=1,6 do group[i]=npc(i,1+i*.2)end
 entities=group;sweep(1,'pierce4');check_contacts('clear','255,256,257,258,259,260')
 for seq=33,60 do entities={};for i=1,8 do entities[i]=npc(1000+seq*10+i,i+1)end;sample(seq)end
 entities=group;apply(2,'255:0.1;256:0.1;257:0.1;258:0.1;259:0.1','pierce4');receipt('impact','applied')
 for i=1,6 do require_true(group[i].health==(i==6 and 100 or 90),'registry lost a piercing contact')end
 finish();ent_living=nil
end
-- TNT prepares native exposure around a remote centre, then commits actual
-- vanilla damage. Neither phase may consult the player's current melee eye.
local explosion,owner=string.rep('b',32),string.rep('c',32)
local function prepare(seq,id)return MineCome.GameplayBlastPrepare(run,seq or 1,id or explosion,owner,0,100,.5,4)end
local function commit(seq,rows,id)return MineCome.GameplayBlastCommit(run,seq or 2,id or explosion,owner,1,0,100,.5,4,rows or '1:0.25')end
local function blast_receipt(event,result)
 local line=logs[#logs];require_true(line:match('"event":"'..event..'"') and line:match('"result":"'..result..'"'),'blast receipt differs: '..line);return line
end
-- A crossbow rocket can only spend its final swept segment once. Neither
-- retirement nor a terminal hit can grant a direct projectile setter.
do
 local function launch(seq,segment,from,to,...)
  return MineCome.GameplayProjectileTrace(run,seq or 1,arrow,segment or 1,0,from or 0,1.45,0,to or 1.6,1.45,'rocket',...)
 end
 local function prime(seq,y,stars,x)
  return MineCome.GameplayBlastPrepare(run,seq or 1,arrow,owner,x or 0,y or 1.6,1.45,2.5,1,stars or 3)
 end
 local function detonate(seq,packed,stars,y)
  return MineCome.GameplayBlastCommit(run,seq or 2,arrow,owner,1,0,y or 1.6,1.45,2.5,packed or '1:0.2',stars or 3)
 end
 local function rocket_receipt(event,result,stars)
  local line=blast_receipt('blast_'..event,result)
  require_true(line:find('"event":"blast_'..event..'","result":"'..result..'"',1,true) and line:find('"power":2.5',1,true) and
   line:find('"firework_stars":'..(stars or 3),1,true) and #line<4000,'wrong rocket blast receipt: '..line)
  return line
 end
 local function retire()
  require_true(MineCome.GameplayProjectileTrace(run,2,string.rep('e',32),1,0,0,1.45,0,1.6,1.45,'rocket',nil,nil,nil,arrow),'rocket retirement failed')
  projectile_receipt('projectile_trace','clear')
 end
 entities={};before=damage_calls
 for _,d in ipairs({1.449,1.45,1.75,1.751})do
  start();launch(1,1,0,d);projectile_receipt('projectile_trace',d>=1.45 and d<=1.75 and 'clear' or 'rejected');finish()
 end
 start();launch(1,1,0,1.6,0,0,0);require_true(projectile_receipt('projectile_trace','rejected'):match('invalid_motion'),'rocket accepted launch motion');finish()
 for _,angle in ipairs({-10,10,20})do
  start();local theta=math.rad(angle)
  MineCome.GameplayProjectileTrace(run,1,arrow,1,0,0,1.45,1.6*math.sin(theta),1.6*math.cos(theta),1.45,'rocket')
  projectile_receipt('projectile_trace',angle==20 and 'rejected' or 'clear');finish()
 end
 start()
 for i=1,64 do launch(i,i,(i-1)*1.5,i*1.5);projectile_receipt('projectile_trace','clear')end
 launch(65,65,96,97.5);require_true(projectile_receipt('projectile_trace','rejected'):match('trajectory_changed'),'rocket exceeded 96m')
 prime(1,96);rocket_receipt('prepare','rejected');finish()
 for _,when in ipairs({'before','after'})do
  start();launch();if when=='before'then retire()end
  prime(1,1.6,7);local empty=rocket_receipt('prepare','empty',7)
  require_true(MineCome._gameplay_combat.active.projectiles[arrow].done and not MineCome._gameplay_combat.active.rockets[arrow],'rocket segment retained after prepare')
  if when=='after'then retire()end
  require_true(prime(1,1.6,7) and logs[#logs]==empty and not prime(1,1.6,6),'changed empty rocket replay')
  prime(2,1.6,7);rocket_receipt('prepare','rejected',7);detonate(3,'1:0.1',7);rocket_receipt('commit','rejected',7);finish()
 end
 for _,case in ipairs({'absent','ordinary','previous','stale','behind','beyond','offset','past_wall','rounded_wall','past_actor','direct','changed_profile'})do
  entities={};start();local y,x=1.6,0
  if case=='ordinary'then trace(1,nil,1,0,1.6)
  elseif case~='absent'then
   if case=='past_wall' or case=='rounded_wall'then ray_hits={{dist=.75,pos={x=0,y=case=='rounded_wall' and .76 or .75,z=1.45},normal={x=0,y=-1,z=0}}}
   elseif case=='past_actor' or case=='direct'then entities={npc(1,1.2)}end
   launch();ray_hits={}
   if case=='previous'then launch(2,2,1.6,3.2);y=1.5
   elseif case=='stale'then clock=clock+.95;launch();clock=clock+.051
   elseif case=='behind'then y=-.001
   elseif case=='beyond'then y=1.601
   elseif case=='offset'then x=.031
   elseif case=='past_wall' or case=='rounded_wall'then projectile_receipt('projectile_trace','scenery');y=.751
   elseif case=='past_actor'then projectile_receipt('projectile_trace','actor');y=.601
   elseif case=='direct'then impact(2);require_true(projectile_receipt('projectile_impact','rejected'):match('trace_only'),'rocket granted direct damage');y=.5
   elseif case=='changed_profile'then trace(2,nil,2,1.6,3.2);projectile_receipt('projectile_trace','rejected')end
  end
  prime(1,y,3,x);rocket_receipt('prepare','rejected')
  prime(2,case=='previous' and 2 or .5);rocket_receipt('prepare','rejected')
  require_true(damage_calls==before,'illegal rocket sweep admitted: '..case);finish()
 end
 entities={};start();launch();launch(2,2,1.6,3.2);prime(1,2.3,1,.029);rocket_receipt('prepare','empty',1);finish()
 start();ray_hits={{dist=.75,pos={x=0,y=.75,z=1.45},normal={x=0,y=-1,z=0}}};launch();ray_hits={};prime(1,.75);rocket_receipt('prepare','empty');finish()
 -- Neither a TNT UUID nor a TNT grant can be relabelled as fireworks.
 start();prepare();require_true(not blast_receipt('blast_prepare','prepared'):match('firework_stars'),'TNT wire changed')
 launch();projectile_receipt('projectile_trace','rejected');detonate();rocket_receipt('commit','rejected');finish()
 start();launch();prepare();require_true(not blast_receipt('blast_prepare','rejected'):match('firework_stars'),'rocket prepared as TNT');finish()
 start();launch()
 for _,bad in ipairs({0,8,1.5,'2'})do require_true(not prime(1,1.6,bad),'invalid stars admitted')end
 require_true(not MineCome.GameplayBlastPrepare(run,1,arrow,owner,0,1.6,1.45,2.5,1) and
  not MineCome.GameplayBlastPrepare(run,1,arrow,owner,0,1.6,1.45,4,1,1) and
  not MineCome.GameplayBlastPrepare(run,1,arrow,owner,0,1.6,1.45,2.5,nil,1),'invalid rocket source fields admitted')
 prime();rocket_receipt('prepare','empty');finish()
 -- Horizontal feet at the launch height give exact distance fixtures.
 -- The two rays point out from the same centre; a shield can hide either.
 local function victim(id,d)
  local v=npc(id,1.6+d)
  function v:GetWorldBBox()return{x=self.pos.x-.3,y=self.pos.y-.3,z=1.45},{x=self.pos.x+.3,y=self.pos.y+.3,z=3.25}end
  return v
 end
 local original_ray,original_sphere=Physics.RayWorldIntersection,System.GetEntitiesInSphere
 local examining,cover,count=false,{},0
 local cover_mask=ent_all
 System.GetEntitiesInSphere=function(center,radius)
  if examining then require_true(radius==5 and center.y==1.6,'rocket sphere radius or centre changed')end
  return entities
 end
 Physics.RayWorldIntersection=function(origin,direction,maximum,mask,skip1,skip2,hits)
  if not examining then return original_ray(origin,direction,maximum,mask,skip1,skip2,hits)end
  count=count+1;local index=count%2==1 and 1 or 2
  require_true(skip1 and skip1~=player.id and skip2==player.id and mask==cover_mask and origin.x==0 and origin.y==1.6 and origin.z==1.45 and
   math.abs(direction.z-(index-1)*.9)<.000001,'invalid rocket LOS sample, origin or exclusions')
  if on_ray then on_ray()end
  local bits=cover[skip1] or '11'
  if bits=='invalid'then return 16 end
  if bits:sub(index,index)=='1'then return 0 end
  local length=math.sqrt(direction.x^2+direction.y^2+direction.z^2)
  hits[1]={dist=length*.5,pos={x=origin.x+direction.x*.5,y=origin.y+direction.y*.5,z=origin.z+direction.z*.5},normal={x=0,y=-1,z=0}}
  return 1
 end
 local function begin_rocket(victims,shields)
  examining=false;entities={};start();launch();projectile_receipt('projectile_trace','clear')
  entities=victims;cover=shields or {};count=0;examining=true;before=damage_calls
 end
 local one,two,hidden,outside=victim(1,3.75),victim(2,1.8),victim(3,1),victim(4,5.001)
 two.health=500;two.max_health=500
 -- Exact mask observed in the development world. Both targets are on
 -- the same line. Living bodies must not block either exposure test.
 local all_before=ent_all
 ent_all,ent_living,cover_mask=287,8,279
 begin_rocket({outside,hidden,two,one,two},{[1]='01',[2]='10',[3]='00'})
 prime();local prepared=rocket_receipt('prepare','prepared')
 require_true(count==6 and prepared:find('"exposure":"01"',1,true) and prepared:find('"exposure":"10"',1,true) and
  not prepared:find('"token":3',1,true) and not prepared:find('"exposure":"00"',1,true),'rocket exposure order, radius or hidden targets differ')
 require_true(prime() and count==6 and not prime(1,1.6,4),'changed rocket prepare replay or repeated rays')
 -- 3 stars produce 11 MC at the centre, 5.5 MC at 3.75m, and 8.8 at 1.8m.
 local packed='1:0.275;2:0.44000001'
 detonate(2,packed);local applied=rocket_receipt('commit','applied')
 require_true(one.health==72.5 and math.abs(two.health-279.999995)<.000001 and hidden.health==100 and outside.health==100 and count==10 and damage_calls==before+2,'rocket falloff, cover recheck or native normalization wrong')
 require_true(detonate(2,packed) and logs[#logs]==applied and not detonate(2,packed,4) and count==10,'rocket replay altered stars or exposure')
 detonate(3,packed);rocket_receipt('commit','rejected');require_true(damage_calls==before+2,'double rocket damage');finish()
 -- Reproduce the two collinear actors on a live single-star burst.
 -- A solid newly introduced behind the first must still block delivery.
 do
  local previous=Physics.RayWorldIntersection
  for _,obstruct in ipairs({false,true})do
   local front,rear=victim(1,1),victim(2,2)
   begin_rocket({front,rear})
   local close=false;local extra=0
   Physics.RayWorldIntersection=function(o,d,_,mask,first,second,out)
    require_true(mask==279,'firework ray skipped terrain or independent objects')
    if first==front.id and second==player.id then return 0 end
    local actor=first==rear.id
    if not actor then
     require_true(first==front.id and second==rear.id,'wrong firework recheck')
     extra=extra+1;if not close then return 0 end
    end
    local length=math.sqrt(d.x*d.x+d.y*d.y+d.z*d.z)
    out[1]={entity=actor and front or nil,dist=length/2,pos={x=o.x+d.x/2,y=o.y+d.y/2,z=o.z+d.z/2},normal={x=0,y=-1,z=0}}
    return 1
   end
   prime(1,1.6,1);rocket_receipt('prepare','prepared',1);close=obstruct
   detonate(2,'1:0.25;2:0.2',1);rocket_receipt('commit','applied',1)
   require_true(extra==4 and front.health==75 and rear.health==(obstruct and 100 or 80),'firework cover or commit recheck failed')
   finish();Physics.RayWorldIntersection=previous
  end
 end
 ent_all,ent_living,cover_mask=all_before,nil,all_before
 -- A malformed living bit must never punch holes in ordinary cover.
 for _,bit in ipairs({3,8,0})do
  ent_living=bit;begin_rocket({hidden},{[3]='00'});prime();rocket_receipt('prepare','empty');finish()
 end
 ent_living=nil
 begin_rocket({hidden},{[3]='00'});prime();rocket_receipt('prepare','empty');require_true(count==2,'fully covered rocket victim not checked');finish()
 begin_rocket({hidden},{[3]='invalid'});prime();rocket_receipt('prepare','rejected');prime(2);rocket_receipt('prepare','rejected');finish()
 -- A terminal actor hit remains eligible at its true contact, without ever
 -- granting the traditional weapon impact path.
 examining=false;entities={npc(1,1.2)};start();launch();projectile_receipt('projectile_trace','actor')
 prime(1,.6,1);rocket_receipt('prepare','prepared',1);detonate(2,'1:0.1',1,.6);rocket_receipt('commit','applied',1)
 require_true(entities[1].health==90,'actor-contact rocket lost blast');finish()
 -- A short pose update between the two messages must not recalculate
 -- falloff. Minecraft resolved a 5.5 damage blast against the prepared box.
 one=victim(1,3.75);begin_rocket({one},{[1]='01'});prime();rocket_receipt('prepare','prepared')
 clock=clock+.065;one.pos.y=one.pos.y+.002
 detonate(2,'1:0.275');local shifted=rocket_receipt('commit','applied')
 require_true(one.health==72.5 and damage_calls==before+1 and count==4 and shifted:match('"result":"damaged"'),
  'two millimetres of animation erased the prepared rocket hit')
 detonate(2,'1:0.275');require_true(damage_calls==before+1 and logs[#logs]==shifted,'animated NPC hit twice');finish()
 -- A tiny move inward cannot authorize higher damage than at detonation.
 one=victim(1,3.75);begin_rocket({one});prime();rocket_receipt('prepare','prepared')
 one.pos.y=one.pos.y-.002;detonate(2,'1:0.2751');rocket_receipt('commit','rejected')
 require_true(one.health==100 and damage_calls==before,'movement increased the blast limit');finish()
 -- Retain the hard five metre radius, even inside the pose tolerance.
 one=victim(1,4.999);begin_rocket({one});prime();rocket_receipt('prepare','prepared')
 one.pos.y=one.pos.y+.002;detonate(2,'1:0.001')
 require_true(rocket_receipt('commit','applied'):match('"reason":"target_changed"') and damage_calls==before,
  'actor outside the blast radius took damage');finish()
 for _,fault in ipairs({'falloff','base','radius','token','stars','center','owner','power','expired','moved','max_health','dead','replacement','cover','partial','bad_ray','during_ray','late_ray','setter'})do
  one,two=victim(1,3.75),victim(2,fault=='radius' and 5 or 1.8)
  begin_rocket({one,two});prime();rocket_receipt('prepare','prepared')
  local reason;local targets='1:0.2'
  if fault=='falloff'then targets='2:0.1;1:0.2751'
  elseif fault=='base'then targets='1:0.55001'
  elseif fault=='radius'then targets='2:0.001'
  elseif fault=='token'then targets='1:0.1;3:0.1'
  elseif fault=='expired'then clock=clock+1.001
  elseif fault=='moved'then one.pos.y=one.pos.y+.2;reason='target_changed'
  elseif fault=='max_health'then one.max_health=101;reason='target_changed'
  elseif fault=='dead'then one.dead=true;reason='target_changed'
  elseif fault=='replacement'then entities[1]=victim(1,3.75);reason='target_changed'
  elseif fault=='cover'then cover[1]='00';reason='occluded'
  elseif fault=='partial'then cover[1]='10';reason='occluded'
  elseif fault=='bad_ray'then cover[1]='invalid';reason='scenery_unknown'
  elseif fault=='during_ray'then on_ray=function()entities[1]=victim(1,3.75)end;reason='target_changed'
  elseif fault=='late_ray'then clock=clock+.99;on_ray=function()clock=clock+.01 end;reason='stale_explosion'
  elseif fault=='setter'then reason='damage_unconfirmed';function one.soul:DealDamage(_,amount)damage_calls=damage_calls+1;one.health=one.health-amount;error('changed then failed')end end
  if fault=='owner'then
   require_true(not MineCome.GameplayBlastCommit(run,2,arrow,string.rep('d',32),1,0,1.6,1.45,2.5,targets,3),'rocket owner changed')
  elseif fault=='power'then
   MineCome.GameplayBlastCommit(run,2,arrow,owner,1,0,1.6,1.45,4,targets)
   require_true(not blast_receipt('blast_commit','rejected'):match('firework_stars'),'TNT consumed rocket grant as TNT damage')
  else
   local stars=fault=='stars' and 4 or 3
   detonate(2,targets,stars,fault=='center' and 1.59 or 1.6);on_ray=nil
   local line=rocket_receipt('commit',reason and 'applied' or 'rejected',stars)
   if reason then require_true(line:find('"reason":"'..reason..'"',1,true),'wrong rocket rejection: '..line)end
   detonate(3);rocket_receipt('commit','rejected')
  end
  local ambiguous=fault=='setter'
  require_true(one.health==(ambiguous and 80 or 100) and two.health==100 and damage_calls==before+(ambiguous and 1 or 0),'invalid rocket damage or replay: '..fault);finish()
 end
 require_true(not next(MineCome._gameplay_combat.last.rockets),'rocket sweeps retained after cleanup')
 Physics.RayWorldIntersection=original_ray;System.GetEntitiesInSphere=original_sphere
 -- At 3073.25 the nearest representable console centre can differ from
 -- Minecraft's true Y by .00012207m. A whole float step must still fail.
 MineCome.GameplayMovementCombatView=function()local v=view_get();v.origin.y=3072;return v end
 for _,allowed in ipairs({true,false})do
  entities={};start();launch(1,1,3072,3073.60009765625);projectile_receipt('projectile_trace','clear')
  one=victim(1,3077-1.6);entities={one};prime(1,3073.25);rocket_receipt('prepare','prepared')
  detonate(2,allowed and '1:0.27501' or '1:0.27502',3,3073.25)
  rocket_receipt('commit',allowed and 'applied' or 'rejected')
  require_true((one.health<100)==allowed,'unbounded or missing float rounding allowance');finish()
 end
 MineCome.GameplayMovementCombatView=view_get
end
local saved_ray=Physics.RayWorldIntersection;local rays,wall=0,'clear'
local blast_points={}
local blast_mask=ent_all
Physics.RayWorldIntersection=function(origin,direction,count,mask,skip1,skip2,out)
 rays=rays+1;require_true(skip1 and skip1~=player.id and skip2==player.id and mask==blast_mask,'blast ray excluded wrong actor')
 blast_points[#blast_points+1]={x=origin.x,y=origin.y,z=origin.z}
 if on_ray then on_ray()end
 if wall=='invalid'then return 16 end
 if wall=='blocked' or wall=='partial' and origin.z<.9 then
  local length=math.sqrt(direction.x^2+direction.y^2+direction.z^2);local d=length*.5
  out[1]={dist=d,pos={x=origin.x+direction.x*.5,y=origin.y+direction.y*.5,z=origin.z+direction.z*.5},normal={x=-direction.x/length,y=-direction.y/length,z=-direction.z/length}};return 1
 end
 return 0
end
do
 local writes={}
 MineCome.GameplayMovementCombatReply=function(k,stream,payload)
  writes[#writes+1]={k,stream,payload};return true
 end
 a=npc(1,102);entities={a};start();local prior=#logs;before=damage_calls
 require_true(prepare() and commit() and commit(),'direct blast operation failed')
 require_true(#logs==prior and #writes==3 and writes[1][1]==run and writes[1][2]=='blast' and
  writes[1][3]:match('"event":"blast_prepare"') and writes[1][3]:match('"exposure":"[01]+"') and
  writes[2][3]:match('"event":"blast_commit"') and writes[2][3]==writes[3][3] and
  damage_calls==before+1 and a.health==75,'direct blast changed receipt, damage or log')
 MineCome.GameplayMovementCombatReply=function()return false end
 require_true(commit() and logs[#logs]=='[MineComeGameplayCombat] '..writes[2][3] and
  damage_calls==before+1,'blast fallback lost payload or repeated damage')
 MineCome.GameplayMovementCombatReply=nil;finish()
end

view_get=MineCome.GameplayMovementCombatView;MineCome.GameplayMovementCombatView=function()error('remote TNT used current melee eye')end
-- Only solid world geometry, never the front victim, occludes the rear
-- victim. Missing mask information retains all obstacle classes.
ent_living,blast_mask=2,5
a=npc(1,102);local other=npc(2,104);other.max_health=500;other.health=500;local control=npc(3,111);entities={a,other,control};start();before=damage_calls
require_true(prepare(),'remote blast prepare failed');local line=blast_receipt('blast_prepare','prepared')
require_true(#line:match('"exposure":"([01]+)"')==45 and not line:match('"token":3'),'pinned45sample lattice or8m radius differs')
local first_rays=rays;require_true(prepare() and rays==first_rays,'duplicate prepare resampled or failed')
require_true(not MineCome.GameplayBlastPrepare(run,1,explosion,owner,0,100.1,.5,4),'changed duplicate prepare admitted')
clock=clock+.5 -- This explicit1s grant is independent of .3s melee snapshots.
require_true(commit(2,'1:0.25;2:0.1'),'multi-target commit failed');blast_receipt('blast_commit','applied')
require_true(a.health==75 and other.health==450 and control.health==100 and damage_calls==before+2,'blast attribution/radius/maxHP normalization failed')
require_true(commit(2,'1:0.25;2:0.1') and damage_calls==before+2,'duplicate blast damaged twice')
require_true(not commit(2,'1:0.5;2:0.1'),'changed duplicate commit admitted');commit(3);require_true(blast_receipt('blast_commit','rejected'):match('stale_explosion'),'committed UUID reused');finish()
ent_living,blast_mask=nil,ent_all
do
 local function quick(seq,id)return MineCome.GameplayBlastPrepare(run,seq or 1,id or explosion,owner,0,100,.5,4,1)end
 entities={npc(2,111)};start();before=damage_calls
 require_true(not MineCome.GameplayBlastPrepare(run,1,explosion,owner,0,100,.5,4,2),'invalid empty mode accepted')
 require_true(quick(),'empty scan did not finish')
 local empty=blast_receipt('blast_prepare','empty')
 require_true(empty:match('"actors":%[%]') and empty:match('"outcomes":%[%]') and
  MineCome._gameplay_combat.active.blasts[explosion].done,'empty scan left an open grant or effects')
 a=npc(1,102);entities={a}
 require_true(quick() and blast_receipt('blast_prepare','empty')==empty,'replayed empty scan sampled a new actor')
 require_true(not prepare(),'changed empty option accepted')
 commit(2);require_true(blast_receipt('blast_commit','rejected'):match('stale_explosion') and damage_calls==before,'empty scan could damage')
 quick(3);require_true(blast_receipt('blast_prepare','rejected'):match('explosion_reused'),'empty UUID reused')
 finish()
 start();require_true(quick(),'native actor scan failed');blast_receipt('blast_prepare','prepared')
 require_true(commit() and a.health==75 and damage_calls==before+1,'nonempty scan lost native damage');finish()
end
for _,mode in ipairs({'blocked','partial','invalid'})do
 wall=mode;a=npc(1,102);entities={a};start();before=damage_calls;prepare()
 if mode=='invalid'then require_true(blast_receipt('blast_prepare','rejected'):match('scenery_unknown'),'malformed native rays admitted')
 else
  line=blast_receipt('blast_prepare','prepared');local exposure=line:match('"exposure":"([01]+)"')
  require_true(exposure:find('0') and (mode=='blocked' or exposure:find('1')),'partial/full native exposure lost')
  wall='clear' -- Later scenery cannot change captured partial/full occlusion.
  commit();line=blast_receipt('blast_commit','applied')
  if mode=='blocked'then require_true(a.health==100 and damage_calls==before and line:match('occluded'),'fully blocked TNT applied vanilla floor damage')
  else require_true(a.health==75 and damage_calls==before+1,'unchanged partial native exposure refused')end
 end
 finish()
end
wall='clear'
-- A delayed chain hit belongs to its prepared volume, even after recoil changes
-- the live bounds or movement carries the same actor outside the blast sphere.
for _,change in ipairs({'movement','reaction','scenery'})do
 a=npc(1,102);entities={a};start();blast_points={};prepare();before=damage_calls
 local prepared_points=blast_points;blast_points={};clock=clock+.2
 if change=='movement'then a.pos.y=112
 elseif change=='reaction'then function a:GetWorldBBox()return{x=-.55,y=101.45,z=.1},{x=.55,y=102.55,z=1.6}end
 else wall='blocked'end
 commit();line=blast_receipt('blast_commit','applied')
 require_true(a.health==75 and damage_calls==before+1 and #prepared_points==45 and #blast_points==0,'commit reinterpreted the prepared actor/exposure snapshot')
 commit();require_true(damage_calls==before+1,'delayed moving actor damage replayed');wall='clear';finish()
end
-- Preparation time is part of the original1s grant, never added onto it.
a=npc(1,102);entities={a};start();local prepared_at=clock;on_ray=function()clock=clock+.005 end;prepare();on_ray=nil
blast_receipt('blast_prepare','prepared');require_true(MineCome._gameplay_combat.active.blasts[explosion].time==prepared_at,'prepare renewed original grant time')
clock=clock+.8;before=damage_calls;commit();require_true(blast_receipt('blast_commit','rejected'):match('stale_explosion') and a.health==100 and damage_calls==before,'ray duration extended blast expiry');finish()
a=npc(1,102);entities={a};start();on_ray=function()clock=clock+.006 end;prepare();on_ray=nil
require_true(blast_receipt('blast_prepare','rejected'):match('prepare_expired'),'native preparation exceeded250ms budget');finish()
for _,fault in ipairs({'replacement','replacement_before_setter','dead','expiry','duplicate_target','owner','setter'})do
 a=npc(1,102);entities={a};start();prepare();before=damage_calls
 local saved_entity=System.GetEntity
 if fault=='replacement'then entities={npc(1,102)}
 elseif fault=='replacement_before_setter'then local reads=0;System.GetEntity=function(id)reads=reads+1;if reads==2 then entities={npc(1,102)}end;return saved_entity(id)end
 elseif fault=='dead'then a.dead=true
 elseif fault=='expiry'then clock=clock+1.001
 elseif fault=='setter'then function a.soul:DealDamage(_,amount)damage_calls=damage_calls+1;a.health=a.health-amount;error('changed then failed')end end
 if fault=='owner'then require_true(not MineCome.GameplayBlastCommit(run,2,explosion,string.rep('d',32),1,0,100,.5,4,'1:0.25'),'changed blast owner accepted')
 else
  commit(2,fault=='duplicate_target' and '1:0.25;1:0.25' or nil);line=logs[#logs]
  require_true(line:match('rejected'),'bad blast commit lacked rejection')
  if fault=='setter'then require_true(line:match('damage_unconfirmed') and a.health==75 and damage_calls==before+1,'unknown blast setter result mislabeled');commit(2);commit(3);require_true(damage_calls==before+1,'ambiguous blast setter retried')
  else require_true(a.health==100 and damage_calls==before,'invalid blast touched health')end
 end
 wall='clear';on_ray=nil;System.GetEntity=saved_entity;finish()
end
-- Oversized exposure and actor sets fail closed instead of truncating targets.
a=npc(1,102);function a:GetWorldBBox()return{x=-2,y=100,z=0},{x=2,y=104,z=5}end;entities={a};start();prepare();require_true(blast_receipt('blast_prepare','rejected'):match('exposure_capacity'),'oversized exposure accepted');finish()
entities={};for i=1,9 do entities[i]=npc(i,102+i*.1)end;start();prepare();require_true(blast_receipt('blast_prepare','rejected'):match('actor_capacity'),'actor overflow silently truncated');finish()
entities={};for i=1,8 do entities[i]=npc(i,102+i*.1)end;start();prepare();require_true(#blast_receipt('blast_prepare','prepared')<4000,'blast receipt exceeds native log ceiling');commit(2,'');finish()
require_true(next(MineCome._gameplay_combat.last.blasts)==nil and MineCome._gameplay_combat.last.blast_last==nil,'blast grants retained after cleanup')
Physics.RayWorldIntersection=saved_ray;MineCome.GameplayMovementCombatView=view_get
-- Fill the registry, then sweep halfway through a blast while a melee
-- snapshot and an arrow contact are still actionable.
do
 start()
 for seq=1,32 do
  entities={};for i=1,(seq==32 and 5 or 8)do entities[i]=npc(1000+seq*10+i,i+1)end
  clock=clock+.1;sample(seq)
 end
 local melee=entities[1]
 local target=npc(2000,2);entities={target};trace(1)
 require_true(projectile_receipt('projectile_trace','actor'):match('"actor_token":254'),'wrong pre-sweep arrow')
 local victims={npc(2001,102),npc(2002,103),npc(2003,104)}
 entities=victims;prepare();blast_receipt('blast_prepare','prepared')
 local p=MineCome._gameplay_combat.active
 require_true(not p.actors[1] and p.actors[249] and p.actors[254] and p.actors[255] and p.actors[257],'registry sweep lost pending targets')
 commit(2,'255:0.25;256:0.25;257:0.25');blast_receipt('blast_commit','applied')
 for _,victim in ipairs(victims)do require_true(victim.health==75,'blast lost an actor across generation 256')end
 entities={target};impact(2,nil,nil,254);require_true(target.health==75,'sweep invalidated live projectile contact')
 entities={melee};hit(1,249,32);require_true(melee.health==90,'sweep invalidated live melee sample')
 local replacement=npc(melee.raw,2);entities={replacement};sample(33)
 require_true(p.samples[33].actors[258]~=nil,'replacement reused a generation')
 local _,changed=hit(2,249,32);local _,stale=hit(3,1,33)
 require_true(changed=='target_changed' and stale=='stale_target' and replacement.health==100,'stale generation damaged replacement')
 hit(4,258,33);require_true(replacement.health==90,'new generation melee rejected')
 local next_arrow=string.rep('d',32);trace(3,next_arrow);impact(4,next_arrow,1,258)
 require_true(replacement.health==65,'new generation projectile rejected')
 entities={};for seq=34,65 do clock=clock+.1;sample(seq)end
 entities={replacement};sample(66);require_true(p.samples[66].actors[259]~=nil,'expired generation reused')
 finish();require_true(not next(p.actors) and not next(p.samples),'actor references retained on stop')
end
print('PASS native combat lifecycle, normalization, replay, identity, occlusion, owned lock cleanup, sword sweeps, Fire Aspect and Flame ticks, weapon, Multishot, Piercing, thrown and rocket trajectories, TNT and rocket blast prepare/commit (simulated engine)')
