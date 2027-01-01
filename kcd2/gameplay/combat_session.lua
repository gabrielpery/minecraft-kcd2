-- SPDX-License-Identifier: GPL-3.0-or-later
-- Native NPC melee adapter, invoked only by the exact-process guarded console
-- worker. Evidence: kcd2-mod-docs 9cb0675 script_bind_2025_01_14 Soul.GetState,
-- Soul.DealDamage(stamina,health,attackerId,suppressHitreaction), Actor.GetMaxHealth,
-- Entity.GetWorldBBox/GetRawId, System.GetEntitiesInSphere. Ray signature and
-- two excluded entities: installed Scripts/Entities/Physics/PressurizedObject.lua
-- 308-315. No guessed offsets. Incoming native damage is NOT intercepted here.
MineCome=MineCome or {}
MineCome._gameplay_combat=MineCome._gameplay_combat or {}
local state=MineCome._gameplay_combat
local LEASE,FRESH=2,.3
local MAX_ACTOR_TOKEN,MAX_LIVE_ACTORS=10000000,256
local BURN_LIFETIME,MAX_BURN_CONFIRMATIONS=15,64
-- A sampled generation can reappear for up to 32 samples. The incoming
-- host retains its name/GUID substantially longer for delayed damage.
local GENERATION_GAP=32
-- Official CombatDebug.TestLock (1324-1327) lists these player-only settings.
-- Zero-distance/zero-timeout prevented native target lock during actual hostile
-- attacks in the paired tools check. This is not a direct engine unlock API.
local LOCK_CVARS={'wh_cs_playermaxopponentdistancetolock','wh_cs_playermaxopponentdistancetounlock','wh_cs_playerunlocktimeout'}
local function finite(v)return type(v)=='number' and v==v and v>-math.huge and v<math.huge end
local function integer(v,a,b)return finite(v) and v==math.floor(v) and v>=a and v<=b end
local function token(v)return type(v)=='string' and #v==32 and v:match('^[0-9a-f]+$')~=nil end
local function vector(v)return type(v)=='table' and finite(v.x) and finite(v.y) and finite(v.z) and math.abs(v.x)<10000000 and math.abs(v.y)<10000000 and math.abs(v.z)<10000000 end
local function copy(v)return{x=v.x,y=v.y,z=v.z}end
local function distance(a,b)return math.sqrt((a.x-b.x)^2+(a.y-b.y)^2+(a.z-b.z)^2)end
local function number(v)return finite(v) and string.format('%.12g',v) or 'null'end
local function boolean(v)return type(v)=='boolean' and tostring(v) or 'null'end
local function clock()local ok,v=pcall(System.GetCurrTime);return ok and finite(v) and v>=0 and v or nil end
local function read(o,k,...)
 if type(o)~='table' or type(o[k])~='function' then return nil end
 local ok,v,w=pcall(o[k],o,...);if ok then return v,w end
end
local function wuid(e)
 local id=type(e)=='table' and type(e.this)=='table' and e.this.id
 if (type(id)=='string' and id~='') or (type(id)=='number' and finite(id) and id>0) or type(id)=='userdata' then
  if __null==nil or id~=__null then return id end
 end
end
local function lock_api(p)
 return System==p.lock_system and System.GetCVar==p.lock_get and System.SetCVar==p.lock_set
end
local function lock_value(p,name)
 if not lock_api(p)then return nil end
 local ok,value=pcall(p.lock_get,name);if ok and finite(value)then return value end
end
local function prepare_lock_policy(p)
 if type(System.GetCVar)~='function' or type(System.SetCVar)~='function'then return false end
 p.lock_system=System;p.lock_get=System.GetCVar;p.lock_set=System.SetCVar;p.lock_entries={};p.lock_policy_restored=true
 -- All baselines must be known before the first write.
 for _,name in ipairs(LOCK_CVARS)do
  local value=lock_value(p,name);if value==nil then return false end
  p.lock_entries[#p.lock_entries+1]={name=name,before=value,applied=0}
 end
 return true
end
local function lock_policy_owned(p)
 if not p.lock_policy_active or not lock_api(p)then return false end
 for _,entry in ipairs(p.lock_entries)do if lock_value(p,entry.name)~=entry.applied then return false end end
 return true
end
local function restore_lock_policy(p)
 if not p.lock_entries then p.lock_policy_active=false;p.lock_policy_restored=true;return true end -- Older module had no CVar writes.
 local restored=true
 for index=#p.lock_entries,1,-1 do local entry=p.lock_entries[index]
  if entry.attempted then
   local value=lock_value(p,entry.name)
   if value==entry.before then -- Already exactly restored, no setter needed.
   elseif value==entry.applied then
    local ok,result=pcall(p.lock_set,entry.name,entry.before)
    if not ok or result==false or lock_value(p,entry.name)~=entry.before then restored=false end
   else restored=false end -- Foreign/unknown value is never overwritten.
  end
 end
 p.lock_policy_active=false;p.lock_policy_restored=restored;return restored
end
local function apply_lock_policy(p)
 p.lock_policy_restored=false
 for _,entry in ipairs(p.lock_entries)do
  if lock_value(p,entry.name)~=entry.before then return false end
  entry.attempted=true -- A throwing setter may already have changed its value.
  local ok,result=pcall(p.lock_set,entry.name,entry.applied)
  if not ok or result==false or lock_value(p,entry.name)~=entry.applied then return false end
 end
 p.lock_policy_active=true;return true
end
local function receipt(p,event,result,extra)
 if event=='terminal' and p.outfit then
  extra=(extra or '')..',"outfit_restored":'..tostring(p.outfit_restored==true)..',"outfit_changes":'..p.outfit.changes
 end
 return '{"schema":1,"run":"'..p.run..'","event":"'..event..'","result":"'..result..'","active":'..tostring(state.active==p and not p.stopped)..',"timers_cancelled":'..tostring(p.timer==nil)..',"lock_policy_active":'..boolean(p.lock_policy_active==true)..',"lock_policy_restored":'..boolean(p.lock_policy_restored)..',"hit_ack":'..p.hit_ack..(extra or '')..'}'
end
local function publish(p,kind,payload)
 local prefix='[MineComeGameplayCombat] '
 if #prefix+#payload>4000 then return false end
 local send=MineCome.GameplayMovementCombatReply
 if kind and type(send)=='function' then
  local ok,written=pcall(send,p.run,kind,payload)
  if ok and written==true then return true end
 end
 local ok,v=pcall(System.LogAlways,prefix..payload);return ok and v~=false
end
local function emit(p,event,result,extra)
 local kind=(event=='projectile_trace' or event=='projectile_impact') and 'projectile' or
    (event=='blast_prepare' or event=='blast_commit') and 'blast'
 return publish(p,kind,receipt(p,event,result,extra))
end
local function stop(p,why)
 if p.stopped then return p.cleanup_complete==true end;p.stopped=true;p.reason=why
 if p.outfit then
  local ok,done=pcall(p.end_outfit,p)
  p.outfit_restored=ok and done==true
  if not p.outfit_restored then p.reason='outfit_cleanup_unconfirmed' end
 end
 p.incoming_restored=true
 if type(MineCome.GameplayCombatIncomingEnd)=='function'then local ok,result=pcall(MineCome.GameplayCombatIncomingEnd,p.run);p.incoming_restored=ok and result~=false end
 if p.timer then local ok,v=pcall(Script.KillTimer,p.timer);if ok and v~=false then p.timer=nil else p.reason='timer_cleanup_failed'end end
 if not restore_lock_policy(p)then p.reason='lock_policy_cleanup_unconfirmed'end
 p.cleanup_complete=p.timer==nil and p.lock_policy_restored==true and p.incoming_restored and p.outfit_restored~=false
 p.burns={};p.burn_last=nil
 p.timer_data=nil;p.projectiles={};p.projectile_last=nil;p.rockets={};p.blasts={};p.blast_last=nil;p.samples={};p.actors={};state.active=nil;state.last=p
 emit(p,'terminal',p.reason,',"ai_events":'..(p.ai_events or 0)..',"ai_skips":'..(p.ai_skips or 0));return p.cleanup_complete
end
local function valid(p)
 local t=clock();if not t or t<p.last_clock or t>=p.deadline or t-p.received>LEASE then return nil,'lease_expired'end
 if player~=p.player or player.id~=p.player_id or player.soul~=p.player_soul or wuid(player)~=p.player_wuid then return nil,'player_changed'end
 if read(player.actor,'IsDead')~=false then return nil,'player_unavailable'end
 if not lock_policy_owned(p)then return nil,'lock_policy_changed'end
 if type(MineCome.GameplayCombatIncomingValidate)=='function' and not MineCome.GameplayCombatIncomingValidate(p.run)then return nil,'incoming_changed'end
 p.last_clock=t;return t
end
local function schedule(p)
 local data={owner=p};local ok,id=pcall(Script.SetTimerForFunction,100,'MineCome_GameplayCombatTick',data,true)
 if not ok or id==nil or id==false then return false end;p.timer=id;p.timer_data=data;return true
end
function MineCome_GameplayCombatTick(data)
 local p=type(data)=='table' and data.owner
 if not p or p~=state.active or p.timer_data~=data then return end;p.timer=nil;p.timer_data=nil
 local t,why=valid(p);if not t then stop(p,why)elseif not schedule(p)then stop(p,'timer_unavailable')end
end
local function actor(e)
 if type(e)~='table' or e==player or not e.id or type(e.soul)~='table' or type(e.actor)~='table' or type(e.soul.DealDamage)~='function' then return nil end
 local hp=read(e.soul,'GetState','health');local maximum=read(e.actor,'GetMaxHealth');local dead=read(e.actor,'IsDead')
 local lo,hi=read(e,'GetWorldBBox');local raw=read(e,'GetRawId');local soul_id=read(e.soul,'GetId')
 if not finite(hp) or not finite(maximum) or maximum<=0 or maximum>1000000 or hp<0 or hp>maximum or type(dead)~='boolean' or not integer(raw,1,9007199254740991) or soul_id==nil or not vector(lo) or not vector(hi) then return nil end
 local width=math.max(hi.x-lo.x,hi.y-lo.y);local height=hi.z-lo.z
 if width<.05 or width>4 or hi.x<=lo.x or hi.y<=lo.y or height<.05 or height>5 then return nil end
 return {entity=e,id=e.id,soul=e.soul,soul_id=soul_id,raw=raw,lo=copy(lo),hi=copy(hi),x=(lo.x+hi.x)/2,y=(lo.y+hi.y)/2,z=lo.z,width=width,height=height,health=hp,max_health=maximum,dead=dead,alive=not dead and hp>0}
end
local function same(a,b)return a and b and a.entity==b.entity and a.id==b.id and a.soul==b.soul and a.soul_id==b.soul_id and a.raw==b.raw end
local function matching_box(old,current,margin)
 margin=margin or .03
 return same(old,current) and distance(old.lo,current.lo)<=margin and distance(old.hi,current.hi)<=margin
end
-- A captured Lua object may remain readable after the engine replaces it.
-- Delayed impacts must resolve the original handle to that same generation.
local function current_actor(old,allow_dead)
 if not old or type(System.GetEntity)~='function'then return nil end
 local ok,entity=pcall(System.GetEntity,old.id)
 if not ok or entity~=old.entity then return nil end
 local current=actor(entity);return same(old,current) and (current.alive or allow_dead) and current or nil
end
-- A walking SetWorldPos can briefly give the native actor physical
-- velocity over a ragdoll without moving its feet or causing injury.
-- Require the real (often asymmetric) box, not the square proxy sent
-- to Minecraft. Never infer contact just from a token or a nearby NPC.
local function touches_floor_actor(a,feet)
 return a and a.dead and a.health==0 and a.height<=1.1 and
  a.lo.z<=feet.z+.25 and a.hi.z>=feet.z-.12 and
  feet.x+.30>=a.lo.x and feet.x-.30<=a.hi.x and
  feet.y+.30>=a.lo.y and feet.y-.30<=a.hi.y
end

-- A passing NPC can separate from the walking player without doing
-- damage. The first observed case was a 0.46 m/s push with no drift.
-- Require a short, outward impulse at the actual standing actor, never
-- an arbitrary velocity towards a nearby proxy or a different floor.
local function touches_walker(a,feet,v,fast)
 if not a or not a.alive or a.height<.9 or a.height>2.5 or a.width>2 or
    a.lo.z>feet.z+.30 or a.lo.z<feet.z-.30 or
    feet.x+.30<a.lo.x or feet.x-.30>a.hi.x or feet.y+.30<a.lo.y or feet.y-.30>a.hi.y then return false end
 local x,y=feet.x-a.x,feet.y-a.y
 local d2=x*x+y*y;local outward=x*v.x+y*v.y
 -- The faster seated-villager exit in Tachov pushed directly away
 -- from less than 75 cm. Do not extend this to a glancing impulse.
 if fast then return d2<=.75^2 and outward>0 and outward*outward>=.90^2*d2*(v.x*v.x+v.y*v.y) end
 return d2<=1 and outward>0 and outward*outward>=.25*d2*(v.x*v.x+v.y*v.y)
end
-- An idle player can be brushed by a passer-by long after the dialogue
-- camera is gone. A recent walk segment or a position write cannot prove
-- that contact. Require an approach by this same live generation, plus
-- actual overlap on both the last sample and the independent readback.
local function approaching(p,sample,id,old,feet,fast)
 for n=p.sequence-1,p.sequence-3,-1 do
  local last=p.samples[n];local a=last and last.actors[id]
  if not a or not a.alive or not same(a,old) or last.time>=sample.time or sample.time-last.time>.2 then break end
  local dx,dy=feet.x-old.x,feet.y-old.y
  local x,y=old.x-a.x,old.y-a.y
  local d=x*x+y*y
  if math.abs(old.z-a.z)>.20 or d>.65^2 then break end
  if d>=.035^2 and x*dx+y*dy>.5*math.sqrt(d*(dx*dx+dy*dy)) then
   if not fast then return true end
   -- Require measured closing speed at least as high as the push.
   -- Small changes in a rotating box are insufficient.
   local closing=math.sqrt((feet.x-a.x)^2+(feet.y-a.y)^2)-math.sqrt(dx*dx+dy*dy)
   if closing>=.08 and closing>=fast*(sample.time-last.time) then return true end
  end
 end
 return false
end
function MineCome.GameplayCombatWalkingContact(run,m,feet,velocity)
 local p=state.active
 if not p or p.run~=run or not m or not MineCome._gameplay_movement or MineCome._gameplay_movement.active~=m or
    m.run~=run or m.entity~=p.player or m.id~=p.player_id or m.terminal or m.stopping or m.lifecycle or
    not m.allow_perspective or not m.flight or not m.body_hidden or not vector(feet) or not vector(velocity) or
    velocity.x^2+velocity.y^2>9 or math.abs(velocity.z)>3 or distance(feet,m.last_owned)>.05 then return false end
 local a,b=m.latest,m.segment
 if not a or a.seq~=m.sequence or a.first or a.falling or a.gliding or a.riptide or a.minecart or a.boat or a.horse or
    m.dialogue or m.last_mount or math.abs(a.target.z-feet.z)>.12 then return false end
 local sample=p.samples[p.sequence]
 local t=valid(p)
 if not t or not sample or t<sample.time or t-sample.time>.15 then return false end
 local contact=m.body_contact
 if contact and (t<contact.at or t-contact.at>.45) then return false end
 local walking=b and b.walk and b.walk>.02 and b.walk<=.32 and m.writes>=1 and
  t>=b.sampled_at and t-b.sampled_at<=.12
 local speed2=velocity.x^2+velocity.y^2
 local still=a.stationary==true and finite(a.received) and t>=a.received and t-a.received<=.15 and
  m.applied and m.applied>=1 and distance(m.last_owned,a.target)<=.01 and
  distance(feet,m.last_owned)<=(contact and contact.still and .04 or .01) and
  speed2>.2^2 and speed2<=1.5^2 and math.abs(velocity.z)<=.15
 if not walking and not still then return false end
 local upright=still or walking and not a.stationary and distance(feet,m.last_owned)<=.01 and
  speed2<=1.5^2 and math.abs(velocity.z)<=.5
 local anchor=still and contact and contact.still and m.last_owned or feet
 local fast=still and speed2>.8^2 and math.sqrt(speed2)
 for id,old in pairs(sample.actors) do
  if not contact or id==contact.id then
   local floor=walking and touches_floor_actor(old,feet)
   local passing=upright and touches_walker(old,anchor,velocity,fast) and
    (not still or contact and contact.still and not fast or approaching(p,sample,id,old,anchor,fast))
   local current=(floor or passing) and current_actor(old,true)
   -- Require overlap twice, on the same re-resolved generation. Never
   -- let a change of identity or state extend the original allowance.
   if current and (floor and touches_floor_actor(current,feet) or passing and touches_walker(current,feet,velocity,fast)) then
    if not contact then m.body_contact={at=t,id=id,still=still and not floor}end
    m.body_contact.last=copy(feet)
    m.contact_ticks=(m.contact_ticks or 0)+1
    return true,floor and 'floor_contact' or still and 'stationary_actor_contact' or 'actor_contact'
   end
  end
 end
 return false
end
-- Minecraft owns ignition and the individual fire ticks. Keep only confirmed
-- damaging contacts, keyed by both the original cause and actor generation.
-- A second hit on a burning actor must not replace the still-active cause.
local function prune_burns(p,t)
 while p.burns[1] and t-p.burns[1].time>=BURN_LIFETIME do table.remove(p.burns,1)end
end
local function remember_burn(p,t,a,source)
 if not same(p.actors[a.token],a)then return end
 prune_burns(p,t)
 if #p.burns>=MAX_BURN_CONFIRMATIONS then table.remove(p.burns,1)end
 p.burns[#p.burns+1]={time=t,actor=a,source=source,remaining=source:sub(1,1)=='s' and 160 or 100}
end
-- Only sweep at capacity. Keep all actionable contacts, including up to
-- six on a Piercing IV flight and any grant currently being assembled.
-- Never recycle a wire token.
local function retain_targets(p,t,preparing)
 local live={}
 local function pin(actors)for id in pairs(actors)do live[id]=p.actors[id]end end
 for _,sample in pairs(p.samples)do pin(sample.actors)end
 for _,g in ipairs(p.burns)do
  if t-g.time<BURN_LIFETIME then live[g.actor.token]=p.actors[g.actor.token]end
 end
 for _,trajectory in pairs(p.projectiles)do
  local c=trajectory.collision
  if c and t-c.time<=FRESH then
   if c.contacts then for _,row in ipairs(c.contacts)do local id=row.actor.token;live[id]=p.actors[id]end
   else local id=c.actor.token;live[id]=p.actors[id]end
  end
 end
 for _,grant in pairs(p.blasts)do if not grant.done and t-grant.time<=1 then pin(grant.actors)end end
 if preparing then pin(preparing)end
 p.actors=live
end
local function actor_token(p,a,t,sampled,preparing)
 local count=0
 for id,old in pairs(p.actors)do
  if same(old,a) and (not old.last_sample or p.sequence-old.last_sample<=GENERATION_GAP)then
   -- A projectile or blast can see the actor before its first identity sample.
   if sampled then old.first_seen=old.first_seen or t;old.last_sample=p.sequence end
   return id
  end
  count=count+1
 end
 if p.next_token>MAX_ACTOR_TOKEN then return nil end
 if count>=MAX_LIVE_ACTORS then
  retain_targets(p,t,preparing)
  count=0;for _ in pairs(p.actors)do count=count+1 end
  if count>=MAX_LIVE_ACTORS then return nil end
 end
 local id=p.next_token;p.next_token=id+1
 if sampled then a.first_seen=t;a.last_sample=p.sequence end
 p.actors[id]=a;return id
end
local function nearby(p)
 local pos=read(p.player,'GetWorldPos');if not vector(pos)then return nil end
 local ok,entities=pcall(System.GetEntitiesInSphere,copy(pos),p.radius)
 if not ok or type(entities)~='table' then return nil end
 local list={};for _,e in pairs(entities)do local a=actor(e)
  if a and distance(pos,{x=a.x,y=a.y,z=a.z})<=p.radius then a.distance=distance(pos,{x=a.x,y=a.y,z=a.z});list[#list+1]=a end
 end
 table.sort(list,function(a,b)if a.distance==b.distance then return a.raw<b.raw end;return a.distance<b.distance end)
 return list
end
function MineCome.GameplayCombatBegin(run,duration_ms,radius,max_actors,no_creative_retaliation)
 if no_creative_retaliation~=nil and type(no_creative_retaliation)~='boolean'then return false,'invalid_begin'end
 if not token(run) or not integer(duration_ms,1000,86400000) or not finite(radius) or radius<4 or radius>32 or not integer(max_actors,1,8) then return false,'invalid_begin'end
 if state.active then return false,'session_owned'end
 if state.last and state.last.lock_policy_restored==false then return false,'lock_policy_cleanup_unconfirmed'end
 if state.last and state.last.incoming_restored==false then return false,'incoming_cleanup_unconfirmed'end
 if state.last and state.last.outfit_restored==false then return false,'outfit_cleanup_unconfirmed'end
 if not System or type(System.GetEntitiesInSphere)~='function' or type(System.GetCurrTime)~='function' or type(System.LogAlways)~='function' or not Script or type(Script.SetTimerForFunction)~='function' or type(Script.KillTimer)~='function' or not Physics or type(Physics.RayWorldIntersection)~='function' or not integer(ent_all,1,2147483647) then return false,'api_unavailable'end
 if type(player)~='table' or not player.id or not wuid(player) or type(player.soul)~='table' or read(player.actor,'IsDead')~=false then return false,'player_unavailable'end
 local t=clock();if not t then return false,'clock_unavailable'end
 local p={run=run,deadline=t+duration_ms/1000,received=t,last_clock=t,player=player,player_id=player.id,player_wuid=wuid(player),player_soul=player.soul,radius=radius,max_actors=max_actors,next_token=1,actors={},samples={},sequence=0,hit_ack=0,projectiles={},projectile_count=0,projectile_ack=0,rockets={},blasts={},blast_count=0,blast_ack=0}
 p.burns={};p.burn_ack=0
 -- An opted-out run starts quiet until the first authoritative guest snapshot.
 p.mode_policy=no_creative_retaliation==true;p.quiet=p.mode_policy;p.mode_seq=0
 if not prepare_lock_policy(p)then return false,'lock_policy_baseline_unavailable'end
 state.active=p;if not schedule(p)then state.active=nil;return false,'timer_unavailable'end
 if not apply_lock_policy(p)then stop(p,'lock_policy_setup_failed');return false,'lock_policy_setup_failed'end
 emit(p,'begin','ready');return true
end
function MineCome.GameplayCombatMode(run,seq,creative)
 local p=state.active;if not p or p.run~=run then return false,'session_missing'end
 if not p.mode_policy or type(creative)~='boolean' or not integer(seq,1,10000000) or seq<=p.mode_seq then return false,'invalid_mode'end
 local t,why=valid(p);if not t then stop(p,why);return false,why end
 -- Do not renew the combat sample lease or touch existing KCD hostility.
 p.mode_seq=seq;p.quiet=creative
 return true
end
function MineCome.GameplayCombatSample(run,sequence,outfit)
 local p=state.active;if not p or p.run~=run then return false,'session_missing'end
 local t,why=valid(p);if not t then stop(p,why);return false,why end
 if not integer(sequence,1,10000000) or sequence<=p.sequence then return false,'invalid_sequence'end
 prune_burns(p,t)
 local attire=''
 if outfit~=nil or p.outfit then
  if not p.outfit then p.end_outfit=MineCome.GameplayOutfitEnd;p.sample_outfit=MineCome.GameplayOutfitSample end
  if type(p.end_outfit)~='function' or type(p.sample_outfit)~='function' then stop(p,'outfit_unavailable');return false,'outfit_unavailable' end
  local ok,done,changed=pcall(p.sample_outfit,p,outfit,t)
  if not ok or done~=true then stop(p,'outfit_unconfirmed');return false,'outfit_unconfirmed' end
  if changed then
   attire=',"outfit":{"code":'..changed.code..',"charisma":'..changed.points..',"clothed":'..tostring(changed.clothed)..'}'
  end
 end
 local list=nearby(p);if not list then stop(p,'enumeration_failed');return false,'enumeration_failed'end
 -- A prompt can only refer to a living actor in this exact sample. A
 -- missing dialog binding must never take down the combat heartbeat.
 local talk,target,key=''
 if list[1] and list[1].distance<6 and type(MineCome.GameplayDialogueHint)=='function' then
  local ok,e,k=pcall(MineCome.GameplayDialogueHint,run)
  if ok and e and type(k)=='string' and #k<=128 and not k:find('[^a-zA-Z0-9_%-]') then target=e;key=k end
 end
 p.sequence=sequence;p.received=t;local sample={time=t,actors={}};local rows={}
 p.samples[sequence]=sample;for id,s in pairs(p.samples)do if t-s.time>FRESH or id<sequence-4 then p.samples[id]=nil end end
 for index=1,math.min(#list,p.max_actors)do local a=list[index];local found=actor_token(p,a,t,true)
  if not found then stop(p,'generation_capacity');return false,'generation_capacity'end
  a.token=found;sample.actors[found]=a
  if a.alive and a.entity==target then talk=',"talk_token":'..found..',"talk_key":"'..key..'"' end
  rows[#rows+1]='{"token":'..found..',"x":'..number(a.x)..',"y":'..number(a.y)..',"z":'..number(a.z)..',"width":'..number(a.width)..',"height":'..number(a.height)..',"health":'..number(a.health)..',"max_health":'..number(a.max_health)..',"alive":'..tostring(a.alive)..'}'
 end
 if type(MineCome.GameplayCombatIncomingSample)=='function' and not MineCome.GameplayCombatIncomingSample(run,sequence,list)then stop(p,'incoming_sample_failed');return false,'incoming_sample_failed'end
 if not emit(p,'sample','sampled',',"seq":'..sequence..',"actors":['..table.concat(rows,',')..']'..talk..attire)then stop(p,'log_failed');return false,'log_failed'end
 return true
end
local function reject(p,seq,why,before,after)
 local extra=',"seq":'..seq..',"before":'..number(before)..',"after":'..number(after)
 p.last_hit={seq=seq,result=why,extra=extra};emit(p,'hit',why,extra);return true,why
end
local function in_proxy(v,a)
 return math.abs(v.x-a.x)<=a.width/2+.05 and math.abs(v.y-a.y)<=a.width/2+.05 and v.z>=a.lo.z-.05 and v.z<=a.hi.z+.05
end
local function contact(origin,direction,a)
 -- Minecraft's Entity dimensions use one square horizontal width; native
 -- characters may have unequal X/Y extents. Re-intersect the actual box rather
 -- than expecting the conservative proxy's front surface to coincide with it.
 local entry,exit=0,4.5
 for _,axis in ipairs({'x','y','z'})do local d=direction[axis];local o=origin[axis]
  if math.abs(d)<.00000001 then if o<a.lo[axis] or o>a.hi[axis] then return nil end
  else local first,last=(a.lo[axis]-o)/d,(a.hi[axis]-o)/d;if first>last then first,last=last,first end
   entry=math.max(entry,first);exit=math.min(exit,last);if entry>exit then return nil end
  end
 end
 if entry<.05 or entry>4.5 then return nil end
 return{x=origin.x+direction.x*entry,y=origin.y+direction.y*entry,z=origin.z+direction.z*entry},entry
end
local function spin_contact(feet,a)
 -- Only the final 0.6m cube can hit. Native Z is up. A shared face without
 -- volume, a wider square proxy or a pass through an earlier box is a miss.
 if feet.x+.3<=a.lo.x or feet.x-.3>=a.hi.x or feet.y+.3<=a.lo.y or feet.y-.3>=a.hi.y or
    feet.z+.6<=a.lo.z or feet.z>=a.hi.z then return nil end
 return {x=math.max(a.lo.x,math.min(feet.x,a.hi.x)),y=math.max(a.lo.y,math.min(feet.y,a.hi.y)),
         z=math.max(a.lo.z,math.min(feet.z+.3,a.hi.z))}
end
local function hit_obstruction(p,current,origin,target,direction,length)
 local hits={};local ok,count=pcall(Physics.RayWorldIntersection,copy(origin),{x=target.x-origin.x,y=target.y-origin.y,z=target.z-origin.z},16,ent_all,p.player_id,current.id,hits)
 if not ok or not integer(count,0,15)then return 'occlusion_unknown'end
 for i=1,16 do local h=hits[i]
  if i>count then if h~=nil then return 'occlusion_unknown'end
  elseif type(h)~='table' or not finite(h.dist) or h.dist<0 or h.dist>length+.01 or not vector(h.pos) or distance(h.pos,{x=origin.x+direction.x*h.dist,y=origin.y+direction.y*h.dist,z=origin.z+direction.z*h.dist})>.03 then return 'occlusion_unknown'
  elseif h.dist<length-.05 then return 'occluded'end
 end
 if hits[17]~=nil then return 'occlusion_unknown'end
end
-- The guest supplies vanilla's ordered damage deltas, not a second set of
-- aim points. Validate the whole list before spending the primary strike.
local function sweep_targets(sample,primary,origin,fx,fy,fz,packed)
 local feet={x=fx,y=fy,z=fz}
 if not vector(feet) or (fx-origin.x)^2+(fy-origin.y)^2>.35^2 or origin.z-fz<-.30 or origin.z-fz>2.60 or
    type(packed)~='string' or #packed==0 or #packed>512 then return nil end
 local seen={[primary]=true};local targets={feet=feet}
 for pair in (packed..';'):gmatch('(.-);')do
  local id,fraction=pair:match('^([1-9]%d*):([%d%.eE%+%-]+)$');id,fraction=tonumber(id),tonumber(fraction)
  if #targets>=7 or not integer(id,1,MAX_ACTOR_TOKEN) or seen[id] or not sample.actors[id] or
     not finite(fraction) or fraction<=0 or fraction>50 then return nil end
  seen[id]=true;targets[#targets+1]={actor=sample.actors[id],fraction=fraction}
 end
 return targets
end
local function sweep_view(p,origin,feet)
 local ok,view=pcall(MineCome.GameplayMovementCombatView,p.run)
 local pos=read(p.player,'GetWorldPos')
 if ok and type(view)=='table' and view.entity==p.player and view.id==p.player_id and vector(view.origin) and
    distance(origin,view.origin)<=.35 and vector(pos) and distance(feet,pos)<=.35 then return copy(view.origin),copy(pos)end
end
local function sweep_reach(primary,a,feet)
 -- Intersect square Minecraft proxy boxes, with native Z up. Merely
 -- touching the expanded box or reaching exactly three metres is a miss.
 local span=(primary.width+a.width)/2+1
 return math.abs(primary.x-a.x)<span and math.abs(primary.y-a.y)<span and
        primary.hi.z+.25>a.lo.z and primary.lo.z-.25<a.hi.z and distance(feet,a)<3
end
local sweep_sight -- shares the precise native cover query below
-- Scripts.pak Scripts/Systems/Crime.lua:4-8 and Scripts/Utils/TableUtils.lua:363-375.
-- SendMessageToEntityData is the documented WUID + typed table binding.
-- Scripts.pak AI/MessageTypes.xml:15, Quests/Final/Barbora/utils/crime/
-- hit/pushstimulus_hit.xml:29-36 and AI/npc/basic/switch/handleStimulusHit.xml.
-- KCD's translateHitReaction.xml:37-51 asks whether Henry drew a weapon.
-- A Minecraft sword has no native weapon, so supply the actual attack kind
-- to the same victim switch. Never add a second hit or force an enemy.
local PUNCH,MELEE,MISSILE,UNPLEASANT=0,1,6,3
local function person(e)return e.class=='NPC' or e.class=='NPC_Female'end
local function notify_hit(p,a,recipient,kind)
 if not kind or not recipient or recipient==p.player_wuid or not person(a.entity) or not XGenAIModule or
    type(XGenAIModule.SendMessageToEntityData)~='function' or type(table.MakeFromType)~='function' then return false end
 -- Respect interactions suppressed by the native story/AI. The stock hit
 -- handler checks these contexts before invoking handleStimulusHit.
 if read(a.soul,'HasScriptContext','switch_disabledHitReaction') or
    read(a.soul,'HasScriptContext','crime_disableHitFromPlayerReaction') or
    read(a.soul,'HasScriptContext','switch_disabledHitBehavioralReaction') then return false end
 local attack=enum_crime_attackKind
 if type(attack)~='table' then return false end
 local crime=attack.armed
 if kind==MISSILE then crime=attack.missile elseif kind==PUNCH then crime=attack.unarmed end
 if not crime then return false end
 local data=table.MakeFromType('switch:stimulus:hit',{attacker=p.player_wuid,victim=recipient,kind=crime,directHit=true,hitStrength=UNPLEASANT})
 if type(data)~='table' or data.attacker~=p.player_wuid or data.kind~=crime or data.victim~=recipient or data.directHit~=true or data.hitStrength~=UNPLEASANT then return false end
 if p~=state.active or p.stopped or p.quiet or not valid(p) or not current_actor(a) or wuid(a.entity)~=recipient then return false end
 return XGenAIModule.SendMessageToEntityData(recipient,'switch:stimulus:hit',data)~=false
end
local function react(p,a,recipient,kind)
 -- No retries. A failed notification must not invalidate a delivered hit.
 local ok,sent=pcall(notify_hit,p,a,recipient,kind)
 if ok and sent then p.ai_events=(p.ai_events or 0)+1
 else p.ai_skips=(p.ai_skips or 0)+1 end
end
local function hit_damage(p,a,fraction,kind)
 local recipient=kind and wuid(a.entity)
 -- Official hostageSituation scripts attribute DealDamage to player.this.id
 -- (WUID). player.id is only the entity handle used by ray/view APIs.
 local before=a.health;local damage=math.min(before,fraction*a.max_health)
 -- Stock DealDamage(...,false) puts an upright human into the 'sleep'
 -- physicalization profile on every ordinary strike, even a fire tick.
 -- Keep KCD's original lethal, blast and animal physics.
 local upright=person(a.entity) and damage<before
 local applied,value=pcall(a.soul.DealDamage,a.soul,0,damage,p.player_wuid,upright)
 local after=read(a.soul,'GetState','health')
 if not finite(after) or after<0 or after>1000000 then after=nil end
 if not applied or value==false or not after or after>before then return 'damage_unconfirmed',before,after end
 -- A delta lost at the wire precision cannot prove a decrease to the host.
 if number(after)==number(before) then return 'no_damage',before,after end
 if kind and after>0 and not p.quiet then react(p,a,recipient,kind) end
 return 'damaged',before,after
end
local function sweep_hit(p,t,sample,primary,origin,targets,row)
 local old=row.actor
 if not old.alive then return 'stale_target'end
 local eye,feet=sweep_view(p,origin,targets.feet)
 if not targets.started or not eye then return 'view_changed'end
 -- A lethal primary still supplies the centre of the sweep. A different
 -- actor at that handle cannot serve as the centre, even after a kill.
 local center=current_actor(primary,true);local current=current_actor(old)
 if not center or not current or not same(p.actors[primary.token],center) or not same(p.actors[old.token],current)then return 'target_changed'end
 if not sweep_reach(primary,old,targets.feet) or not sweep_reach(center,current,targets.feet) or
    not sweep_reach(center,current,feet)then return 'out_of_reach'end
 local obstruction=sweep_sight(p,origin,old)
 if not obstruction and (distance(eye,origin)>0 or distance(old,current)>0 or old.height~=current.height)then
  obstruction=sweep_sight(p,eye,current)
 end
 if obstruction then return obstruction end
 -- Every earlier hit reaction and each ray can change the scene. Rebind
 -- both handles and the owned player/lock directly before this one setter.
 local last_eye,last_feet=sweep_view(p,origin,targets.feet)
 if not last_eye or distance(eye,last_eye)>.03 then return 'view_changed'end
 local anchor=current_actor(primary,true);local again=current_actor(old)
 if not matching_box(center,anchor) or not matching_box(current,again) or not same(p.actors[primary.token],anchor) or
    not same(p.actors[old.token],again)then return 'target_changed'end
 if not sweep_reach(anchor,again,targets.feet) or not sweep_reach(anchor,again,last_feet)then return 'out_of_reach'end
 local ended=valid(p)
 if not ended or state.active~=p or p.stopped then return 'view_changed'end
 if ended-t>.1 or ended-sample.time>FRESH or p.samples[targets.source_seq]~=sample then return 'stale_target'end
 return hit_damage(p,again,row.fraction,MELEE)
end
function MineCome.GameplayCombatHit(run,sequence,actor_token,source_seq,fraction,ox,oy,oz,tx,ty,tz,riptide,...)
 local p=state.active;if not p or p.run~=run then return false,'session_missing'end
 local t,why=valid(p);if not t then stop(p,why);return false,why end
 if not integer(sequence,1,10000000)then return false,'invalid_sequence'end
 if sequence==p.hit_ack and p.last_hit and p.last_hit.seq==sequence then emit(p,'hit',p.last_hit.result,p.last_hit.extra);return true end
 if sequence<=p.hit_ack then return false,'replayed_sequence'end
 -- Consume even rejected requests before invoking an engine setter. A timeout
 -- or exception never permits the same attack to be applied a second time.
 p.hit_ack=sequence;p.received=t
 local origin,target={x=ox,y=oy,z=oz},{x=tx,y=ty,z=tz}
 local punch=riptide=='punch'
 if punch then
  if select('#',...)~=0 then return reject(p,sequence,'invalid_hit')end
  riptide=nil
 end
 if riptide~=nil and riptide~=true or not integer(actor_token,1,MAX_ACTOR_TOKEN) or not integer(source_seq,1,10000000) or not finite(fraction) or fraction<=0 or fraction>50 or not vector(origin) or not vector(target)then return reject(p,sequence,'invalid_hit')end
 local sample=p.samples[source_seq];local old=sample and sample.actors[actor_token]
 if not sample or t-sample.time>FRESH or not old or not old.alive then return reject(p,sequence,'stale_target')end
 local sweep
 if select('#',...)~=0 then
  if not riptide and select('#',...)==4 then sweep=sweep_targets(sample,actor_token,origin,...)end
  if not sweep then return reject(p,sequence,'invalid_hit')end
  sweep.source_seq=source_seq
 end
 local list=nearby(p);local current
 for _,a in ipairs(list or {})do if same(old,a)then current=a;break end end
 if not current or not same(p.actors[actor_token],current) or not current.alive then return reject(p,sequence,'target_changed')end
 local length=distance(origin,target);local direction,spin_valid,feet
 if riptide then
  if length>4.01 then return reject(p,sequence,'out_of_reach')end
  local ok,check=pcall(MineCome.GameplayMovementTakeRiptide,run,p.player,p.player_id,origin)
  if not ok or type(check)~='function'then return reject(p,sequence,'view_changed')end
  spin_valid=check;feet=target;target=spin_contact(feet,current)
  if not target or not spin_contact(feet,old)then return reject(p,sequence,'out_of_reach')end
  origin.z=oz+.3;length=distance(origin,target)
  if length>0 then direction={x=(target.x-ox)/length,y=(target.y-oy)/length,z=(target.z-origin.z)/length}end
 else
  local view_ok,view=pcall(function()return MineCome.GameplayMovementCombatView(run)end)
  if not view_ok or type(view)~='table' or view.entity~=p.player or view.id~=p.player_id or not vector(view.origin) or not vector(view.direction) or distance(origin,view.origin)>.35 then return reject(p,sequence,'view_changed')end
  if length<.05 or length>4.5 or not in_proxy(target,current)then return reject(p,sequence,'out_of_reach')end
  direction={x=(tx-ox)/length,y=(ty-oy)/length,z=(tz-oz)/length}
  local norm=math.sqrt(view.direction.x^2+view.direction.y^2+view.direction.z^2)
  if math.abs(norm-1)>.01 or (direction.x*view.direction.x+direction.y*view.direction.y+direction.z*view.direction.z)<.985 then return reject(p,sequence,'aim_changed')end
  target,length=contact(origin,direction,current)
  if not target then return reject(p,sequence,'out_of_reach')end
 end
 local obstacle=direction and hit_obstruction(p,current,origin,target,direction,length)
 if obstacle then return reject(p,sequence,obstacle)end
 if not lock_policy_owned(p)then stop(p,'lock_policy_changed');return false,'lock_policy_changed'end
 local again
 if riptide then
  again=current_actor(current)
  local point=again and spin_contact(feet,again)
  if not point or distance(point,target)>.03 then return reject(p,sequence,'target_changed')end
  local ok,owned=pcall(spin_valid)
  if not ok or owned~=true then return reject(p,sequence,'view_changed')end
 else again=actor(current.entity)end
 local ended=clock()
 if not ended or ended<t or ended-t>.1 or ended-sample.time>FRESH or not same(current,again) or not again.alive or player~=p.player or player.id~=p.player_id or wuid(player)~=p.player_wuid then return reject(p,sequence,'target_changed')end
 -- Observe the real native lock state; the owned player-only CVar policy above
 -- does not establish hostile free-camera behavior by itself.
 local locked_before=read(p.player.player,'IsLockedToOpponent',again.id)
 if sweep then
  sweep.started=sweep_view(p,origin,sweep.feet)~=nil
  local fresh=current_actor(current)
  if not matching_box(current,fresh) or not same(p.actors[actor_token],fresh)then return reject(p,sequence,'target_changed')end
  local checked=valid(p)
  if not checked or state.active~=p or p.stopped then return reject(p,sequence,'view_changed')end
  if checked-t>.1 or checked-sample.time>FRESH or p.samples[source_seq]~=sample then return reject(p,sequence,'stale_target')end
  again=fresh
 end
 local result,before,after=hit_damage(p,again,fraction,punch and PUNCH or MELEE)
 local locked_after=read(p.player.player,'IsLockedToOpponent',again.id)
 if result=='damage_unconfirmed'then return reject(p,sequence,result,before,after)end
 local source='s'..string.format('%.0f',sequence)
 if not riptide and result=='damaged' and after>0 then remember_burn(p,t,old,source)end
 local extra=',"seq":'..sequence..',"before":'..number(before)..',"after":'..number(after)..',"locked_before":'..boolean(locked_before)..',"locked_after":'..boolean(locked_after)
 if sweep and result=='damaged'then
  local rows={}
  for i,row in ipairs(sweep)do
   local outcome,hp,left=sweep_hit(p,t,sample,old,origin,sweep,row)
   if outcome=='damaged' and left>0 then remember_burn(p,t,row.actor,source)end
   rows[i]='{"token":'..row.actor.token..',"result":"'..outcome..'","before":'..number(hp)..',"after":'..number(left)..'}'
  end
  extra=extra..',"sweep":['..table.concat(rows,',')..']'
 end
 p.last_hit={seq=sequence,result=result,extra=extra}
 emit(p,'hit',result,p.last_hit.extra);return true
end
local function burn_targets(packed)
 if type(packed)~='string' or #packed==0 or #packed>768 then return nil end
 local seen,rows={},{}
 for pair in (packed..';'):gmatch('(.-);')do
  local id,source,remaining,fraction=pair:match('^([1-9]%d*):([as][0-9a-f]+):([1-9]%d*):([%d%.eE%+%-]+)$')
  id,remaining,fraction=tonumber(id),tonumber(remaining),tonumber(fraction)
  if #rows>=8 or not integer(id,1,MAX_ACTOR_TOKEN) or seen[id] or not finite(fraction) or fraction<=0 or fraction>.05 then return nil end
  local sword=source:sub(1,1)=='s'
  if sword then
   if not source:match('^s[1-9]%d*$') or not integer(tonumber(source:sub(2)),1,10000000)then return nil end
  elseif not token(source:sub(2))then return nil end
  if not integer(remaining,20,sword and 140 or 80) or remaining%20~=0 then return nil end
  seen[id]=true;rows[#rows+1]={token=id,source=source,remaining=remaining,fraction=fraction}
 end
 return rows
end
local function burn_tick(p,t,source_seq,row)
 local grant
 for i=#p.burns,1,-1 do
  local g=p.burns[i]
  if g.actor.token==row.token and g.source==row.source then
   -- Spend even stale, rejected or ambiguous ticks. Neither a later sample
   -- nor a new packet sequence may recover an earlier fire interval.
   if row.remaining>=g.remaining then return 'invalid_source'end
   grant=g;g.remaining=row.remaining
   if row.remaining==20 then table.remove(p.burns,i)end
   break
  end
 end
 local sample=p.samples[source_seq];local old=sample and sample.actors[row.token]
 if not old or not old.alive or t-sample.time>FRESH then return 'stale_target'end
 if not grant or not same(grant.actor,old)then return 'invalid_source'end
 -- No new aiming or proximity test. Re-resolve the actor after all earlier
 -- setters and recheck the player, lock and sample at the point of damage.
 local current=current_actor(old)
 if not current or not same(p.actors[row.token],current)then return 'target_changed'end
 local ended=valid(p)
 if not ended or state.active~=p or p.stopped then return 'target_changed'end
 local again=current_actor(old)
 if not same(current,again) or not same(p.actors[row.token],again) or not lock_policy_owned(p) or
    player~=p.player or player.id~=p.player_id or player.soul~=p.player_soul or wuid(player)~=p.player_wuid or
    read(player.actor,'IsDead')~=false then return 'target_changed'end
 local now=clock()
 if not now or now<ended or now>=p.deadline or now-t>.1 or now-sample.time>FRESH or p.samples[source_seq]~=sample then return 'stale_target'end
 if now-grant.time>=BURN_LIFETIME then return 'invalid_source'end
 return hit_damage(p,again,row.fraction)
end
function MineCome.GameplayCombatBurn(run,sequence,source_seq,packed,...)
 local p=state.active;if not p or p.run~=run then return false,'session_missing'end
 local t,why=valid(p);if not t then stop(p,why);return false,why end
 if select('#',...)~=0 or not integer(sequence,1,10000000) or not integer(source_seq,1,10000000)then return false,'invalid_request'end
 if sequence==p.burn_ack and p.burn_last then
  local last=p.burn_last
  if source_seq~=last.sample or packed~=last.packed then return false,'request_changed'end
  if not publish(p,nil,last.payload)then stop(p,'log_failed');return false,'log_failed'end
  return true,'duplicate'
 end
 if sequence<=p.burn_ack then return false,'replayed_request'end
 local targets=burn_targets(packed)
 if not targets then return false,'invalid_targets'end
 p.burn_ack=sequence;p.burn_last=nil;p.received=t;prune_burns(p,t)
 local rows={}
 for i,row in ipairs(targets)do
  local result,before,after=burn_tick(p,t,source_seq,row)
  rows[i]='{"token":'..row.token..',"source":"'..row.source..'","remaining":'..row.remaining..',"result":"'..result..'","before":'..number(before)..',"after":'..number(after)..'}'
 end
 local payload=receipt(p,'burn','applied',',"seq":'..sequence..',"rows":['..table.concat(rows,',')..']')
 p.burn_last={sample=source_seq,packed=packed,payload=payload}
 if not publish(p,nil,payload)then stop(p,'log_failed');return false,'log_failed'end
 return true,'applied'
end
-- Only launch uses the shooter's eye. Weapons may subsequently report a
-- vanilla damage fraction. Thrown items receive a trace only, even on actors.
-- Yarn 1.21.1+build.3, runtime/evidence/latency-20261228: ThrowablePotionItem,
-- ExperienceBottleItem, SnowballItem, EggItem, EnderPearlItem use divergence 1.
-- ProjectileEntity.txt:218-255,305-364 normalizes before the independent
-- component dispersion, scales by speed, then adds the owner's movement.
local THROW_SPEED={throw=1.5,potion=.5,experience=.7}
local PIERCE_LEVEL={pierce1=1,pierce2=2,pierce3=3,pierce4=4}
-- Yarn 1.21.1+build.3, runtime/evidence/latency-20261229/CrossbowItem.txt
-- getSpeed:96, shoot:183, createArrowEntity:358 and FireworkRocketEntity.txt
-- tick:208. Crossbow rockets use 1.6f plus spread, with no Elytra acceleration.
local ROCKET_POWER,ROCKET_RADIUS=2.5,5
local DISPERSION=math.sqrt(3)*.0172275
local LOB_COS,LOB_SIN=math.cos(math.rad(20)),math.sin(math.rad(20))
local function launch_origin(view,origin,profile,mx,my,mz)
 -- Only a live, owned glide can authorize an inherited airborne launch.
 if profile=='glide' and not vector(view.glide_eye)then return false end
 if distance(origin,view.origin)<=.6 then return true end
 if not vector(view.glide_eye)then return false end
 if distance(origin,view.glide_eye)<=.6 then return true end
 local prev=view.previous_glide_eye
 if not vector(prev)then return false end
 if distance(origin,prev)<=.6 then return true end
 -- A release is consumed before the next movement publication. Only
 -- admit one additional tick if BOTH accepted eyes and the inherited
 -- launch velocity agree with that step. Never advance the camera.
 if profile~='glide' or not view.glide_stride then return false end
 local prior={x=origin.x-mx,y=origin.y-my,z=origin.z-mz}
 local back={x=view.glide_eye.x-mx,y=view.glide_eye.y-my,z=view.glide_eye.z-mz}
 return distance(prior,view.glide_eye)<=.22 and distance(back,prev)<=.22
end
local function launch_matches(view,direction,profile,origin,target,mx,my,mz)
 if not profile or PIERCE_LEVEL[profile] or profile=='rocket' then return direction.x*view.x+direction.y*view.y+direction.z*view.z>=.97 end
 -- Remove inherited motion only for checking launch. The native ray always
 -- follows the complete displacement, including the shooter's contribution.
 local dx,dy,dz=target.x-origin.x-(mx or 0),target.y-origin.y-(my or 0),target.z-origin.z-(mz or 0)
 local length=math.sqrt(dx*dx+dy*dy+dz*dz);local speed=THROW_SPEED[profile]
 if profile=='glide'then
  -- Yarn 1.21.1+build.3 ProjectileEntity:345-364, BowItem:126 and
  -- TridentItem:144 (airborne-combat-20261230-1646). Check the dispersed
  -- muzzle velocity separately. Raycast the entire inherited displacement.
  return length>=.28 and length<=3.1 and dx*view.x+dy*view.y+dz*view.z>=.97*length
 end
 if math.abs(length-speed)>speed*DISPERSION+.002 then return false end -- native coordinate rounding
 local z=view.z
 if profile~='throw' then
  -- z = -sin(pitch). Only the vertical term uses pitch-20 degrees.
  z=z*LOB_COS+math.sqrt(math.max(0,1-z*z))*LOB_SIN
 end
 local norm=math.sqrt(view.x*view.x+view.y*view.y+z*z)
 return dx*view.x+dy*view.y+dz*z>=.97*norm*length
end
local function point_json(v)return '{"x":'..number(v.x)..',"y":'..number(v.y)..',"z":'..number(v.z)..'}'end
local function actor_json(a)
 if not a then return 'null'end
 return '{"token":'..a.token..',"x":'..number(a.x)..',"y":'..number(a.y)..',"z":'..number(a.z)..',"width":'..number(a.width)..',"height":'..number(a.height)..',"health":'..number(a.health)..',"max_health":'..number(a.max_health)..',"alive":'..tostring(a.alive)..'}'
end
local function projectile_reply(p,request,result,reason,point,normal,a,before,after,rows)
 point=point or {x=0,y=0,z=0};normal=normal or {x=0,y=0,z=0}
 local extra=',"seq":'..request[1]..',"projectile":"'..request[3]..'","segment":'..request[4]..',"reason":"'..(reason or '')..'","contact":'..point_json(point)..',"normal":'..point_json(normal)..',"actor_token":'..(a and a.token or 0)..',"actor":'..actor_json(a)..',"before":'..number(before)..',"after":'..number(after)
 if rows then
  local key=request[2]=='projectile_trace' and 'contacts' or 'outcomes'
  extra=extra..',"'..key..'":['..table.concat(rows,',')..']'
 end
 -- Never cache a partial volley as a standalone retry, or retain its buffer.
 if request.replies then
  p.projectile_last=nil
  request.replies[#request.replies+1]=receipt(p,request[2],result,extra)
  return true,result
 end
 p.projectile_last={request=request,event=request[2],result=result,extra=extra}
 if not emit(p,request[2],result,extra)then stop(p,'log_failed');return false,'log_failed'end
 return true,result
end
local function projectile_request(run,request)
 local p=state.active;if not p or p.run~=run then return nil,'session_missing'end
 local t,why=valid(p);if not t then stop(p,why);return nil,why end
 if not integer(request[1],1,10000000) or not token(request[3]) or not integer(request[4],1,10000)then return nil,'invalid_request'end
 if request.replies and request[1]<=p.projectile_ack then return nil,'replayed_request'end
 if request[1]==p.projectile_ack and p.projectile_last then
  local previous=p.projectile_last
  -- An invalid request can have holes in its optional motion fields. Lua's
  -- length operator would let a changed duplicate hide behind such a hole.
  local fields=request[2]=='projectile_impact' and 8+request[8] or 15
  for i=1,fields do if request[i]~=previous.request[i]then return nil,'request_changed'end end
  emit(p,previous.event,previous.result,previous.extra);return nil,'duplicate'
 end
 if request[1]<=p.projectile_ack then return nil,'replayed_request'end
 -- Consume first, including failures. A native setter's ambiguous result cannot
 -- become another attack by resubmitting or changing an existing request.
 p.projectile_ack=request[1];p.received=t
 return p,t
end
local function projectile_close(p,id)
 local s=p.projectiles[id];if s then p.projectiles[id]={done=true,profile=s.profile}end
end
local function projectile_reject(p,request,reason)
 local id=request[3];p.rockets[id]=nil
 if not p.projectiles[id] and request[11]~=nil and p.projectile_count<4096 then
  -- Even a refused throw cannot be retried as a weapon under the same id.
  p.projectiles[id]={done=true,profile=request[11]=='rocket' and 'rocket' or nil};p.projectile_count=p.projectile_count+1
 else projectile_close(p,id)end
 return projectile_reply(p,request,'rejected',reason)
end
-- Yarn1.21.1+build.3 PersistentProjectileEntity.getEntityCollision delegates to
-- ProjectileUtil's six-argument overload, which expands the target box by0.3f.
-- Match that float promoted to double on the actual native rectangle; this
-- margin does not alter scenery rays or melee reach/contact. Inspected bytecode:
-- runtime/evidence/projectile-impact-source-20261109/ProjectileUtil.txt:228-264.
local PROJECTILE_ACTOR_MARGIN=.30000001192092896
local function segment_contact(origin,direction,length,a)
 local entry,exit=0,length;local normal={x=-direction.x,y=-direction.y,z=-direction.z}
 for _,axis in ipairs({'x','y','z'})do local d,o=direction[axis],origin[axis]
  local lo,hi=a.lo[axis]-PROJECTILE_ACTOR_MARGIN,a.hi[axis]+PROJECTILE_ACTOR_MARGIN
  if math.abs(d)<.00000001 then if o<lo or o>hi then return nil end
  else local first,last=(lo-o)/d,(hi-o)/d;local sign=-1
   if first>last then first,last=last,first;sign=1 end
   if first>entry then entry=first;normal={x=0,y=0,z=0};normal[axis]=sign end
   exit=math.min(exit,last);if entry>exit then return nil end
  end
 end
 if entry<0 or entry>length then return nil end
 return{x=origin.x+direction.x*entry,y=origin.y+direction.y*entry,z=origin.z+direction.z*entry},entry,normal
end
-- KCD2 1.5.5.0 still returns a target's own body as a hit when the
-- target is the second exclusion (see the rocket check in PROGRESS.md).
-- Put the shooter first for flight and the sampled actor first for blast
-- exposure. Keep both exclusions and test the full scenery mask for cover.
local function scenery_ray(first,second,origin,direction,length,mask)
 if length<.000001 then return true,nil end
 local hits={};local ok,count=pcall(Physics.RayWorldIntersection,copy(origin),{x=direction.x*length,y=direction.y*length,z=direction.z*length},16,mask or ent_all,first,second,hits)
 if not ok or not integer(count,0,15)then return false end
 local nearest
 for i=1,16 do local h=hits[i]
  if i>count then if h~=nil then return false end
  elseif type(h)~='table' or not finite(h.dist) or h.dist<0 or h.dist>length+.01 or not vector(h.pos) or not vector(h.normal) or
   math.abs(h.normal.x^2+h.normal.y^2+h.normal.z^2-1)>.05 or
   distance(h.pos,{x=origin.x+direction.x*h.dist,y=origin.y+direction.y*h.dist,z=origin.z+direction.z*h.dist})>.03 then return false
  elseif not nearest or h.dist<nearest.dist then nearest={dist=h.dist,pos=copy(h.pos),normal=copy(h.normal),entity=mask and h.entity}end
 end
 if hits[17]~=nil then return false end
 return true,nearest
end
local function projectile_contacts(origin,target,direction,length,prior)
 local center={x=(origin.x+target.x)/2,y=(origin.y+target.y)/2,z=(origin.z+target.z)/2}
 local ok,entities=pcall(System.GetEntitiesInSphere,center,length/2+5)
 if not ok or type(entities)~='table'then return nil end
 local contacts,seen={},prior and {};local count=0
 for _,entity in pairs(entities)do
  count=count+1;if count>128 then return nil end
  local a=actor(entity)
  -- Piercing checks living bodies here, so a malformed native actor cannot
  -- be treated as empty space by the subsequent non-living scenery ray.
  if prior and entity~=player and not a and (type(entity)~='table' or entity.actor~=nil or entity.soul~=nil)then return nil end
  if a and a.alive and (not seen or not seen[entity])then
   if seen then seen[entity]=true end
   local point,dist,normal=segment_contact(origin,direction,length,a)
   if point and prior then
    for _,old in ipairs(prior)do if same(old,a)then point=nil;break end end
   end
   if point then contacts[#contacts+1]={actor=a,point=point,dist=dist,normal=normal}end
  end
 end
 if #contacts>1 then table.sort(contacts,function(a,b)if a.dist==b.dist then return a.actor.raw<b.actor.raw end;return a.dist<b.dist end)end
 return contacts
end
-- Installed Scripts.pak, Cloth.lua:83-84 uses ent_living, ent_rigid and
-- ent_sleeping_rigid as mask bits. Only subtract a single verified living
-- bit from ent_all, retaining terrain and every other native obstacle class.
local function solid_mask()
 if not integer(ent_all,1,2147483647) or not integer(ent_living,1,ent_all-1) or math.floor(ent_all/ent_living)%2~=1 then return nil end
 local bit=ent_living;while bit%2==0 do bit=bit/2 end
 if bit==1 then return ent_all-ent_living end
end
-- KCD2 1.5.5.0 also reports the same NPC as an independent collider.
-- Observed in the development build: h.entity resolves to that exact table,
-- and only the first exclusion reliably skips it. Never discard an entire
-- physics class. Trace again from just before the hit, excluding only that
-- verified actor. This still catches a wall directly behind or inside it.
local function solid_ray(first,second,origin,direction,length,mask)
 local ok,hit=scenery_ray(first,second,origin,direction,length,mask)
 if not ok or not hit or not hit.entity then return ok,hit end
 local seen,offset={},0
 for i=1,9 do
  local e=hit.entity
  if type(e)~='table' or not e.id or e.id==first or seen[e]then break end
  if e~=player then
   local a=actor(e)
   if not a or not a.alive or type(System.GetEntity)~='function'then break end
   local valid,current=pcall(System.GetEntity,a.id)
   if not valid or current~=e then break end
  end
  seen[e]=true
  first,second=e.id,first
  offset=offset+math.max(0,hit.dist-.001)
  if offset>=length then return false end
  local start={x=origin.x+direction.x*offset,y=origin.y+direction.y*offset,z=origin.z+direction.z*offset}
  ok,hit=scenery_ray(first,second,start,direction,length-offset,mask)
  if not ok or not hit then return ok,hit end
  if not hit.entity then break end
 end
 hit.dist=hit.dist+offset
 return true,hit
end
-- Like an explosion, a sword arc can catch more than one living actor.
-- Only solid scenery shields the secondary actor. Put that actor first so
-- the ray to its centre does not hit its own independent body in KCD2.
sweep_sight=function(p,eye,a)
 local middle={x=a.x,y=a.y,z=a.z+a.height/2}
 local length=distance(eye,middle)
 if length<=.000001 then return nil end
 local direction={x=(middle.x-eye.x)/length,y=(middle.y-eye.y)/length,z=(middle.z-eye.z)/length}
 local ok,hit=solid_ray(a.id,p.player_id,eye,direction,length,solid_mask() or ent_all)
 if not ok then return 'occlusion_unknown'end
 if hit and hit.dist<length-.001 then return 'occluded'end
end
local function pierce_sweep(p,origin,target,direction,length,prior)
 local mask=solid_mask()
 if not mask then return nil,'scenery_unknown'end
 local contacts=projectile_contacts(origin,target,direction,length,prior)
 if not contacts then return nil,'actors_unknown'end
 local ok,scenery=solid_ray(p.player_id,nil,origin,direction,length,mask)
 if not ok then return nil,'scenery_unknown'end
 return contacts,scenery
end
local function pierce_trace(p,request,t,trajectory,origin,target,direction,length,level)
 local contacts,scenery=pierce_sweep(p,origin,target,direction,length,trajectory.hit)
 if not contacts then return projectile_reject(p,request,scenery)end
 local rows,granted,preparing={},{},{}
 -- Include the first actor beyond the damage allowance. Vanilla uses that
 -- collision to discard the arrow, even if nearer Minecraft hits spent slots.
 for _,row in ipairs(contacts)do
  if #granted>=level+2-#trajectory.hit or scenery and scenery.dist<=row.dist+.001 then break end
  local current=current_actor(row.actor)
  if not matching_box(row.actor,current)then return projectile_reject(p,request,'target_changed')end
  local found=actor_token(p,current,t,false,preparing)
  if not found or preparing[found]then return projectile_reject(p,request,'actor_capacity')end
  row.actor.token=found;preparing[found]=row.actor;granted[#granted+1]=row
  rows[#rows+1]='{"actor":'..actor_json(row.actor)..',"contact":'..point_json(row.point)..'}'
 end
 local ended,why=valid(p);if not ended then stop(p,why);return false,why end
 if ended-t>.1 then return projectile_reject(p,request,'trace_expired')end
 trajectory.segment=request[4];trajectory.distance=trajectory.distance+length;trajectory.endpoint=target
 if #granted>0 then
  trajectory.collision={time=t,contacts=granted,origin=origin,direction=direction,length=length,scenery=scenery~=nil}
 elseif scenery then projectile_close(p,request[3])end
 return projectile_reply(p,request,scenery and 'scenery' or 'clear','',scenery and scenery.pos or target,scenery and scenery.normal,nil,nil,nil,rows)
end
-- Minecraft can stop a projectile before native scenery or an actor.
-- Release only known, distinct flights on a fresh launch. A closed ID
-- remains in the session ledger and can never fly or deal damage again.
local function retire_flights(p,id,segment,batch)
 if segment~=1 or p.projectiles[id] or type(batch)~='string' or #batch<32 or #batch>512 or #batch%32~=0 then return false end
 local seen={}
 for offset=1,#batch,32 do
  local old=batch:sub(offset,offset+31)
  if not token(old) or old==id or seen[old] or not p.projectiles[old]then return false end
  seen[old]=true
 end
 for old in pairs(seen)do projectile_close(p,old)end
 return true
end
local function segment_geometry(ox,oy,oz,tx,ty,tz,profile)
 local origin,target={x=ox,y=oy,z=oz},{x=tx,y=ty,z=tz}
 if not vector(origin) or not vector(target)then return nil end
 local length=distance(origin,target)
 if length<.000001 or length>(profile=='glide' and 7.125 or 4) or
  profile=='rocket' and (length<1.45 or length>1.75)then return nil end
 return origin,target,length
end
local function continuation_error(trajectory,profile,segment,origin)
 if trajectory.done or trajectory.collision then return 'projectile_finished'end
 if trajectory.profile~=profile then return 'profile_changed'end
 if segment~=trajectory.segment+1 or distance(origin,trajectory.endpoint)>.03 then return 'trajectory_changed'end
end
local function projectile_trace(replies,run,sequence,id,segment,ox,oy,oz,tx,ty,tz,profile,mx,my,mz,retired)
 local request={sequence,'projectile_trace',id,segment,ox,oy,oz,tx,ty,tz,profile,mx,my,mz,retired,replies=replies}
 local p,t=projectile_request(run,request);if not p then return t=='duplicate',t end
 local level,rocket=PIERCE_LEVEL[profile],profile=='rocket'
 if profile~=nil and not rocket and profile~='glide' and not level and not THROW_SPEED[profile]then return projectile_reject(p,request,'invalid_profile')end
 if rocket and p.blasts[id]then return projectile_reject(p,request,'explosion_reused')end
 if profile=='glide' and segment==1 then
  if not finite(mx) or not finite(my) or not finite(mz) or mx*mx+my*my+mz*mz>16.000001 then
   return projectile_reject(p,request,'invalid_motion')
  end
 elseif mx~=nil or my~=nil or mz~=nil then
  if not THROW_SPEED[profile] or segment~=1 or not finite(mx) or not finite(my) or not finite(mz) or
   mx*mx+my*my>.160000001 or math.abs(mz)>.65 then return projectile_reject(p,request,'invalid_motion')end
 end
 local origin,target,length=segment_geometry(ox,oy,oz,tx,ty,tz,profile)
 if not origin then return projectile_reject(p,request,'invalid_segment')end
 local direction={x=(tx-ox)/length,y=(ty-oy)/length,z=(tz-oz)/length}
 if retired~=nil and not retire_flights(p,id,segment,retired)then return projectile_reject(p,request,'invalid_retirement')end
 local trajectory=p.projectiles[id]
 if trajectory then
  local why=continuation_error(trajectory,profile,segment,origin)
  if why then return projectile_reject(p,request,why)end
  -- An otherwise valid volley may cross the distance or age limit on just
  -- one flight. Return its ordinary terminal rejection alongside the others.
  if t-trajectory.started>10 or trajectory.distance+length>(rocket and 96 or 64)then return projectile_reject(p,request,'trajectory_changed')end
 else
  if segment~=1 or p.projectile_count>=4096 then return projectile_reject(p,request,'projectile_capacity')end
  local active=0
  for old_id,s in pairs(p.projectiles)do
   if not s.done and t-s.started>10 then projectile_close(p,old_id)elseif not s.done then active=active+1 end
  end
  if active>=16 then return projectile_reject(p,request,'projectile_capacity')end
  local ok,view=pcall(function()return MineCome.GameplayMovementCombatView(run)end)
  if not ok or type(view)~='table' or view.entity~=p.player or view.id~=p.player_id or not vector(view.origin) or not vector(view.direction) or
   not launch_origin(view,origin,profile,mx,my,mz) or math.abs(view.direction.x^2+view.direction.y^2+view.direction.z^2-1)>.02 or
   not launch_matches(view.direction,direction,profile,origin,target,mx,my,mz)then return projectile_reject(p,request,'launch_changed')end
  trajectory={started=t,segment=0,distance=0,profile=profile};p.projectiles[id]=trajectory;p.projectile_count=p.projectile_count+1
 end
 if level then
  trajectory.hit=trajectory.hit or {}
  return pierce_trace(p,request,t,trajectory,origin,target,direction,length,level)
 end
 local contacts=projectile_contacts(origin,target,direction,length)
 if not contacts then return projectile_reject(p,request,'actors_unknown')end
 local nearest=contacts[1];local a=nearest and nearest.actor
 local scene_ok,scenery=scenery_ray(p.player_id,a and a.id or nil,origin,direction,length)
 if not scene_ok then return projectile_reject(p,request,'scenery_unknown')end
 local ended,why=valid(p);if not ended then stop(p,why);return false,why end
 if ended-t>.1 then return projectile_reject(p,request,'trace_expired')end
 trajectory.segment=segment;trajectory.distance=trajectory.distance+length;trajectory.endpoint=copy(target)
 local wall_first=scenery and (not nearest or scenery.dist<=nearest.dist+.001)
 if rocket then
  -- An earlier Minecraft collision can end this segment. Keep only its
  -- traversable portion, independent of retirement or a terminal native hit.
  local extent=nearest and nearest.dist or length
  if wall_first then
   local pos=scenery.pos
   local along=(pos.x-ox)*direction.x+(pos.y-oy)*direction.y+(pos.z-oz)*direction.z
   extent=math.max(0,math.min(extent,scenery.dist,along))
  end
  p.rockets[id]={time=ended,origin=origin,direction=direction,length=extent}
 end
 if wall_first then
  projectile_close(p,id);return projectile_reply(p,request,'scenery','',scenery.pos,scenery.normal)
 end
 if a then
  local current=actor(a.entity)
  if not matching_box(a,current) or not current.alive then return projectile_reject(p,request,'target_changed')end
  local found=actor_token(p,current,ended)
  if not found then return projectile_reject(p,request,'actor_capacity')end
  current.token=found
  if profile and profile~='glide'then projectile_close(p,id)
  else trajectory.collision={time=ended,actor=current,point=nearest.point,normal=nearest.normal,origin=copy(origin),direction=direction,length=length}end
  return projectile_reply(p,request,'actor','',nearest.point,nearest.normal,current)
 end
 return projectile_reply(p,request,'clear','',target,{x=0,y=0,z=0})
end
function MineCome.GameplayProjectileTrace(...)
 return projectile_trace(nil,...)
end
-- Multishot batches only ordinary arrows. Check every row before the first
-- sweep and freeze its values before calling the engine. Each flight keeps
-- the single-arrow grant and requires its own later impact to deal damage.
function MineCome.GameplayProjectileVolley(run,sequence,...)
 local p=state.active;if not p or p.run~=run then return false,'session_missing'end
 local count=select('#',...)
 if count<2 or count>3 or not integer(sequence,1,10000001-count)then return false,'invalid_volley'end
 if sequence<=p.projectile_ack then return false,'replayed_request'end
 local seen,rows,replies={},{},{}
 for i=1,count do
  local input=select(i,...)
  if type(input)~='table'then return false,'invalid_volley'end
  local row={}
  for key,value in next,input do
   if not integer(key,1,8)then return false,'invalid_volley'end
   row[key]=value
  end
  local id,segment=row[1],row[2]
  if not token(id) or seen[id] or not integer(segment,1,10000)then return false,'invalid_volley'end
  local origin=segment_geometry(row[3],row[4],row[5],row[6],row[7],row[8])
  if not origin then return false,'invalid_segment'end
  local trajectory=p.projectiles[id]
  if trajectory then
   local reason=continuation_error(trajectory,nil,segment,origin)
   if reason then return false,reason end
  elseif segment~=1 then return false,'trajectory_changed'end
  seen[id]=true;rows[i]=row
 end
 for i,row in ipairs(rows)do
  local seq=sequence+i-1
  local ok,traced=pcall(projectile_trace,replies,run,seq,row[1],row[2],row[3],row[4],row[5],row[6],row[7],row[8])
  if not ok or not traced or #replies~=i or state.active~=p or p.projectile_ack~=seq then
   if state.active==p then stop(p,'volley_failed')end
   return false,'volley_failed'
  end
 end
 local payload='{"schema":1,"run":"'..run..'","event":"projectile_volley","seq":'..sequence..',"replies":['..table.concat(replies,',')..']}'
 if not publish(p,'projectile',payload)then stop(p,'log_failed');return false,'log_failed'end
 return true,'projectile_volley'
end
local function pierce_targets(trajectory,packed)
 if type(packed)~='string' or #packed==0 or #packed>512 then return nil end
 local limit=PIERCE_LEVEL[trajectory.profile]+1-#trajectory.hit
 local targets={}
 -- Validate the complete ordered prefix before the first native write.
 for pair in (packed..';'):gmatch('(.-);')do
  local id,fraction=pair:match('^([1-9]%d*):([%d%.eE%+%-]+)$');id,fraction=tonumber(id),tonumber(fraction)
  local row=trajectory.collision.contacts[#targets+1]
  if #targets>=limit or not row or id~=row.actor.token or not finite(fraction) or fraction<=0 or fraction>50 then return nil end
  targets[#targets+1]={row=row,fraction=fraction}
 end
 return targets
end
local function pierce_current(p,trajectory,row)
 local c=trajectory.collision
 local initial=current_actor(row.actor)
 -- Match the ordinary arrow's 15 cm contact tolerance between requests.
 -- Keep the tighter 3 cm stability guard within a single physics query.
 if not matching_box(row.actor,initial,.15) or not same(p.actors[row.actor.token],initial)then return nil,'target_changed'end
 -- Re-sweep in order before each setter. Earlier hit reactions can move
 -- the next body, and new bodies or scenery can enter the granted segment.
 local contacts,scenery=pierce_sweep(p,c.origin,trajectory.endpoint,c.direction,c.length,trajectory.hit)
 if not contacts then return nil,scenery end
 local first=contacts[1]
 if not first or not matching_box(initial,first.actor)then return nil,'target_changed'end
 local current=current_actor(row.actor)
 if not matching_box(first.actor,current) or not matching_box(row.actor,current,.15) or not same(p.actors[row.actor.token],current)then return nil,'target_changed'end
 local point,dist=segment_contact(c.origin,c.direction,c.length,current)
 if not point or distance(point,row.point)>.15 then return nil,'target_changed'end
 if scenery and scenery.dist<=dist+.001 then return nil,'occluded'end
 return current
end
local function pierce_impact(p,request,t,trajectory)
 local c=trajectory.collision
 if request[5]~=0 or request[6]~=0 or request[7]~=trajectory.profile or request[8]~=1 then return projectile_reply(p,request,'rejected','invalid_impact')end
 if not c or trajectory.segment~=request[4] or t-c.time>FRESH then return projectile_reply(p,request,'rejected','stale_impact')end
 local targets=pierce_targets(trajectory,request[9])
 if not targets then return projectile_reply(p,request,'rejected','invalid_targets')end
 local outcomes,failed={},false
 for _,target in ipairs(targets)do
  local old=target.row.actor
  local result,reason,before,after='rejected','prior_rejected',nil,nil
  if not failed then
   local current,problem=pierce_current(p,trajectory,target.row)
   local ended,why=valid(p);if not ended then stop(p,why);return false,why end
   if ended-t>.1 or ended-c.time>FRESH then reason='stale_impact'
   elseif not current then reason=problem
   else
    result,before,after=hit_damage(p,current,target.fraction,MISSILE)
    if result=='damage_unconfirmed' then result='rejected';reason='damage_unconfirmed'
    else reason='';trajectory.hit[#trajectory.hit+1]=old end
   end
   failed=result=='rejected'
  end
  outcomes[#outcomes+1]='{"actor_token":'..old.token..',"result":"'..result..'","reason":"'..reason..'","before":'..number(before)..',"after":'..number(after)..'}'
 end
 -- The UUID was closed before validation. Restore only a wholly successful
 -- clear trajectory, without its spent collision grant.
 if not failed and not c.scenery then trajectory.collision=nil;p.projectiles[request[3]]=trajectory end
 return projectile_reply(p,request,'applied','',trajectory.endpoint,nil,nil,nil,nil,outcomes)
end
function MineCome.GameplayProjectileImpact(run,sequence,id,segment,actor_token,fraction,profile,...)
 -- Never silently ignore launch data attached to a weapon impact. Include
 -- the extra fields in duplicate detection even on a rejected request.
 local request={sequence,'projectile_impact',id,segment,actor_token,fraction,profile,select('#',...),...}
 local p,t=projectile_request(run,request);if not p then return t=='duplicate',t end
 local trajectory=p.projectiles[id];local collision=trajectory and trajectory.collision
 projectile_close(p,id) -- Consume before any native damage setter, including errors.
 p.rockets[id]=nil -- A rocket can only damage through its separate blast grant.
 if trajectory and PIERCE_LEVEL[trajectory.profile]then return pierce_impact(p,request,t,trajectory)end
 if trajectory and trajectory.profile and trajectory.profile~='glide'then return projectile_reply(p,request,'rejected','trace_only')end
 if profile~=(trajectory and trajectory.profile) or request[8]>3 or request[9]~=nil or request[10]~=nil or request[11]~=nil then return projectile_reply(p,request,'rejected','invalid_impact')end
 if not integer(actor_token,1,MAX_ACTOR_TOKEN) or not finite(fraction) or fraction<=0 or fraction>50 then return projectile_reply(p,request,'rejected','invalid_damage')end
 if not trajectory or trajectory.segment~=segment or not collision or collision.actor.token~=actor_token or t-collision.time>FRESH then return projectile_reply(p,request,'rejected','stale_impact')end
 local current=current_actor(collision.actor)
 if not current or not same(p.actors[actor_token],current)then return projectile_reply(p,request,'rejected','target_changed')end
 local point,length,normal=segment_contact(collision.origin,collision.direction,collision.length,current)
 if not point or distance(point,collision.point)>.15 then return projectile_reply(p,request,'rejected','target_changed')end
 local scene_ok,scenery=scenery_ray(p.player_id,current.id,collision.origin,collision.direction,length)
 if not scene_ok then return projectile_reply(p,request,'rejected','scenery_unknown')end
 if scenery and scenery.dist<length-.001 then return projectile_reply(p,request,'rejected','occluded')end
 local ended,why=valid(p);if not ended then stop(p,why);return false,why end
 local again=current_actor(current)
 if ended-t>.1 or ended-collision.time>FRESH or not again or distance(current.lo,again.lo)>.03 or distance(current.hi,again.hi)>.03 then return projectile_reply(p,request,'rejected','target_changed')end
 again.token=actor_token
 local result,before,after=hit_damage(p,again,fraction,MISSILE)
 if result=='damage_unconfirmed'then return projectile_reply(p,request,'rejected','damage_unconfirmed',point,normal,again,before,after)end
 again.health=after;again.alive=after>0 and read(again.entity.actor,'IsDead')==false
 if result=='damaged' and again.alive then remember_burn(p,t,again,'a'..id)end
 return projectile_reply(p,request,result,'',point,normal,again,before,after)
end
-- Owned vanilla TNT uses its explosion centre, never the current melee eye.
-- Prepare freezes a native actor/exposure grant for at most one second. Commit
-- checks the same actor generations before damage. Scenery exposure belongs to
-- the detonation snapshot too; later collider movement cannot undo that event.
-- Hit reactions may animate bounds during transport; damage belongs to the
-- frozen detonation volume, not the actor's later pose or position.
-- This separate grant does not extend the existing .3s melee/arrow snapshots.
local function blast_reply(p,request,result,reason,actors,outcomes)
 local prepare=request[2]=='blast_prepare' and request[1] or request[5]
 local extra=',"seq":'..request[1]..',"explosion":"'..request[3]..'","owner":"'..request[4]..'","prepare_seq":'..prepare..',"center":'..point_json({x=request[6],y=request[7],z=request[8]})..',"power":'..request[9]..',"reason":"'..(reason or '')..'","actors":['..table.concat(actors or {},',')..'],"outcomes":['..table.concat(outcomes or {},',')..']'
 if request[12]then extra=extra..',"firework_stars":'..request[12]end
 p.blast_last={request=request,event=request[2],result=result,extra=extra}
 if not emit(p,request[2],result,extra)then stop(p,'log_failed');return false,'log_failed'end
 return true,result
end
local function blast_request(run,request)
 local p=state.active;if not p or p.run~=run then return nil,'session_missing'end
 local t,why=valid(p);if not t then stop(p,why);return nil,why end
 if not integer(request[1],1,10000000) or not token(request[3]) or not token(request[4]) or not integer(request[5],0,10000000) or
  not vector({x=request[6],y=request[7],z=request[8]}) or type(request[10])~='string' or #request[10]>512 or
  not (request[9]==4 and request[12]==nil or request[9]==ROCKET_POWER and integer(request[12],1,7))then return nil,'invalid_blast'end
 if p.blast_owner and p.blast_owner~=request[4]then return nil,'owner_changed'end
 if request[1]==p.blast_ack and p.blast_last then
  local old=p.blast_last;for i=1,12 do if request[i]~=old.request[i]then return nil,'request_changed'end end
  emit(p,old.event,old.result,old.extra);return nil,'duplicate'
 end
 if request[1]~=p.blast_ack+1 then return nil,'replayed_request'end
 p.blast_ack=request[1];p.blast_owner=request[4];p.received=t;return p,t
end
local function float32(v)
 -- Proxy dimensions are Java floats. Round positive normal doubles to nearest
 -- even IEEE754 binary32 without depending on unavailable Lua5.3 pack APIs.
 local m,e=math.frexp(v);local scaled=m*16777216;local n=math.floor(scaled);local tail=scaled-n
 if tail>.5 or tail==.5 and n%2==1 then n=n+1 end
 return math.ldexp(n,e-24)
end
local function blast_exposure(p,a,center)
 -- Vanilla Explosion.getExposure traces collidable blocks. Another victim
 -- cannot shield this one. With no verified living bit, keep all geometry.
 local mask=solid_mask() or ent_all
 local width,height=float32(a.width),float32(a.height)
 local dx,dy=1/(2*width+1),1/(2*height+1);local offset=(1-math.floor(1/dx)*dx)/2
 local samples={};local x=0
 while x<=1 do local y=0;while y<=1 do local z=0;while z<=1 do
  if #samples>=128 then return nil,'exposure_capacity'end
  -- Pinned Explosion.getExposure iterates MC X,Y,Z; native axes are X,-Z,Y.
  local point={x=a.x-width/2+x*width+offset,y=a.y+width/2-z*width-offset,z=a.z+y*height}
  local length=distance(point,center);local visible=true
  if length>.000001 then
   local direction={x=(center.x-point.x)/length,y=(center.y-point.y)/length,z=(center.z-point.z)/length}
   local ok,hit=solid_ray(a.id,p.player_id,point,direction,length,mask);if not ok then return nil,'scenery_unknown'end
   visible=not hit or hit.dist>=length-.001
  end
  samples[#samples+1]=visible and '1' or '0';z=z+dx
 end;y=y+dy end;x=x+dx end
 return table.concat(samples)
end
local function consume_rocket(p,id,t,center)
 local sweep=p.rockets[id];p.rockets[id]=nil
 local flight=p.projectiles[id]
 if not flight or flight.profile~='rocket'then return nil end
 projectile_close(p,id)
 if not sweep or t-sweep.time>1 then return nil end
 local a,d,length=sweep.origin,sweep.direction,sweep.length
 if length<.000001 then return distance(a,center)<=.000001 and sweep.time or nil end
 local along=(center.x-a.x)*d.x+(center.y-a.y)*d.y+(center.z-a.z)*d.z
 -- The lateral allowance cannot extend the segment through a collider.
 if along<-.000001 or along>length+.000001 or distance(center,{x=a.x+along*d.x,y=a.y+along*d.y,z=a.z+along*d.z})>.03 then return nil end
 return sweep.time
end
-- Yarn 1.21.1+build.3, runtime/evidence/latency-20261229/
-- FireworkRocketEntity.txt:524-658 explode. Sight runs from the detonation
-- to feet and half height. Distance to feet determines the damage ceiling.
local function rocket_exposure(p,a,center)
 -- FireworkRocketEntity.explode also tests block cover, even for a victim
 -- directly behind the body struck by the rocket. Recompute on commit too.
 local mask=solid_mask() or ent_all
 local samples={}
 for i=0,1 do
  local point={x=a.x,y=a.y,z=a.z+i*.5*float32(a.height)}
  local length=distance(center,point);local visible=true
  if length>.000001 then
   local direction={x=(point.x-center.x)/length,y=(point.y-center.y)/length,z=(point.z-center.z)/length}
   local ok,hit=solid_ray(a.id,p.player_id,center,direction,length,mask);if not ok then return nil,'scenery_unknown'end
   visible=not hit or hit.dist>=length-.001
  end
  samples[i+1]=visible and '1' or '0'
 end
 return table.concat(samples)
end
local function rocket_damage_allowed(grant,a,fraction)
 local maximum=5+2*grant.stars
 if distance(grant.center,a)>=ROCKET_RADIUS or fraction>maximum/20 then return false end
 -- Minecraft uses its original double centre. The console delivers binary32.
 -- Bound the nearest possible feet distance by half a float step per axis
 -- (at most 0.5mm), for falloff only. Never widen the sweep or the radius.
 local squared=0
 for _,axis in ipairs({'x','y','z'})do
  local c=grant.center[axis];local _,exponent=math.frexp(c)
  local rounding=c==0 and 0 or math.min(.0005,math.ldexp(1,exponent-25))
  local delta=math.max(0,math.abs(c-tonumber(number(a[axis])))-rounding)
  squared=squared+delta*delta
 end
 local scale=float32(math.sqrt(math.max(0,ROCKET_RADIUS-float32(math.sqrt(squared)))/ROCKET_RADIUS))
 local limit=float32(maximum*scale)
 -- Allow single-precision health subtraction, never exceeding base damage.
 return limit>0 and fraction*20<=limit+.00001
end
function MineCome.GameplayBlastPrepare(run,sequence,id,owner,cx,cy,cz,power,finish_empty,stars)
 if (finish_empty~=nil or stars~=nil) and finish_empty~=1 then return false,'invalid_blast'end
 local request={sequence,'blast_prepare',id,owner,0,cx,cy,cz,power,'',finish_empty,stars}
 local p,t=blast_request(run,request);if not p then return t=='duplicate',t end
 if p.blasts[id]then return blast_reply(p,request,'rejected','explosion_reused')end
 local center={x=cx,y=cy,z=cz};local sweep_time
 if stars then
  sweep_time=consume_rocket(p,id,t,center)
  if not sweep_time then return blast_reply(p,request,'rejected','invalid_rocket')end
 elseif p.projectiles[id] and p.projectiles[id].profile=='rocket'then return blast_reply(p,request,'rejected','invalid_source')end
 if p.blast_count>=4096 then return blast_reply(p,request,'rejected','explosion_capacity')end
 local active=0;for _,grant in pairs(p.blasts)do if not grant.done then if t-grant.time>1 then grant.done=true;grant.actors={}else active=active+1 end end end
 if active>=16 then return blast_reply(p,request,'rejected','explosion_capacity')end
 local grant={time=t,done=true,owner=owner,sequence=sequence,center=center,actors={},power=power,stars=stars}
 p.blasts[id]=grant;p.blast_count=p.blast_count+1
 local radius=stars and ROCKET_RADIUS or 8
 local ok,entities=pcall(System.GetEntitiesInSphere,copy(center),radius);if not ok or type(entities)~='table'then return blast_reply(p,request,'rejected','actors_unknown')end
 local list,seen={},{};local count=0
 for _,entity in pairs(entities)do count=count+1;if count>128 then return blast_reply(p,request,'rejected','actors_unknown')end
  local a=actor(entity);if a and a.alive and not seen[entity] and distance(center,a)<=radius then seen[entity]=true;list[#list+1]=a end
 end
 if not stars and #list>8 then return blast_reply(p,request,'rejected','actor_capacity')end
 table.sort(list,function(a,b)return a.raw<b.raw end);local rows,preparing={},{}
 local exposure=stars and rocket_exposure or blast_exposure
 for _,a in ipairs(list)do
  local mask,why=exposure(p,a,center);if not mask then return blast_reply(p,request,'rejected',why)end
  if not stars or mask~='00'then
   if #rows>=8 then return blast_reply(p,request,'rejected','actor_capacity')end
   local current=current_actor(a);if not current or stars and not matching_box(a,current)then return blast_reply(p,request,'rejected','target_changed')end
   local found=actor_token(p,current,t,false,preparing)
   if not found then return blast_reply(p,request,'rejected','actor_capacity')end
   a.token=found;a.exposure=mask;preparing[found]=a
   rows[#rows+1]=actor_json(a):sub(1,-2)..',"exposure":"'..mask..'"}'
  end
 end
 local ended,why=valid(p);if not ended then stop(p,why);return false,why end
 if ended-t>.25 or sweep_time and ended-sweep_time>1 then return blast_reply(p,request,'rejected','prepare_expired')end
 -- Only the owning game can certify an empty sphere. The UUID is
 -- already spent and grant.done stays true, so no later mutation can pass.
 if finish_empty==1 and #rows==0 then return blast_reply(p,request,'empty','')end
 grant.actors=preparing;grant.done=false -- Age starts at the original prepare clock, including ray work.
 return blast_reply(p,request,'prepared','',rows)
end
-- FireworkRocketEntity.explode calculates the falloff once at detonation.
-- The commit checks every submitted fraction against the frozen actor below,
-- before applying any damage. Do not silently change that limit again if an
-- animation changes a valid target's feet by millimetres during the round trip.
local function rocket_target(grant,old,current)
 return matching_box(old,current) and old.max_health==current.max_health and distance(grant.center,current)<ROCKET_RADIUS
end
function MineCome.GameplayBlastCommit(run,sequence,id,owner,prepare,cx,cy,cz,power,packed,stars)
 local request={sequence,'blast_commit',id,owner,prepare,cx,cy,cz,power,packed,nil,stars}
 local p,t=blast_request(run,request);if not p then return t=='duplicate',t end
 local grant=p.blasts[id]
 if not grant or grant.done or grant.sequence~=prepare or grant.owner~=owner or grant.power~=power or grant.stars~=stars or
  t-grant.time>1 or distance(grant.center,{x=cx,y=cy,z=cz})>.000001 then
  if grant and grant.stars then grant.done=true;grant.actors={}end
  return blast_reply(p,request,'rejected','stale_explosion')
 end
 grant.done=true -- Consume the entire UUID before any setter, even on failure.
 local targets,seen={},{}
 if packed~='' then
  for row in (packed..';'):gmatch('(.-);')do
   local a,b=row:match('^(%d+):([%d%.eE%+%-]+)$');a,b=tonumber(a),tonumber(b)
   if not integer(a,1,MAX_ACTOR_TOKEN) or not finite(b) or b<=0 or b>50 or seen[a] or #targets>=8 or
    stars and (not grant.actors[a] or not rocket_damage_allowed(grant,grant.actors[a],b))then
    grant.actors={};return blast_reply(p,request,'rejected','invalid_targets')
   end
   seen[a]=true;targets[#targets+1]={token=a,fraction=b}
  end
 end
 local outcomes={}
 for _,target in ipairs(targets)do
  local old=grant.actors[target.token];local current=current_actor(old);local reason
  if not current or not same(p.actors[target.token],current)then reason='target_changed'
  elseif not old.exposure:find('1',1,true)then reason='occluded'
  elseif stars then
   if not rocket_target(grant,old,current)then reason='target_changed'
   else
    local mask,problem=rocket_exposure(p,current,grant.center)
    if not mask then reason=problem elseif mask~=old.exposure then reason='occluded'end
   end
  end
  local ended,why=valid(p);if not ended then stop(p,why);return false,why end
  if ended-grant.time>1 then reason='stale_explosion'end
  local again=current_actor(old)
  if not reason and (not same(current,again) or stars and not rocket_target(grant,old,again))then reason='target_changed'end
  local result,before,after='rejected',nil,nil
  if not reason then
   before=again.health;local damage=math.min(before,target.fraction*old.max_health)
   local applied,value=pcall(again.soul.DealDamage,again.soul,0,damage,p.player_wuid,false)
   after=read(again.soul,'GetState','health')
   if stars and (not finite(after) or after<0 or after>1000000)then after=nil end
   if not applied or not finite(after) or after<0 or after>before+.01 or stars and (value==false or after>before)then reason='damage_unconfirmed'
   else result=after<before and 'damaged' or 'no_damage';reason=''end
  end
  outcomes[#outcomes+1]='{"actor_token":'..target.token..',"result":"'..result..'","reason":"'..reason..'","before":'..number(before)..',"after":'..number(after)..'}'
 end
 grant.actors={};return blast_reply(p,request,'applied','',nil,outcomes)
end
function MineCome.GameplayCombatEnd(run)
 local p=state.active
 if not p then if state.last and state.last.run==run then emit(state.last,'terminal',state.last.reason);return state.last.cleanup_complete==true end;return false,'session_missing'end
 if p.run~=run then return false,'session_owned'end;return stop(p,'explicit_stop')
end
