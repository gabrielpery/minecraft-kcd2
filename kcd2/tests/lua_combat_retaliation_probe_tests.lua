local run=string.rep('d',32);local checks=0
local function check(v,m)checks=checks+1;if not v then error(m,2)end end
local function setup(options)
 options=options or {};local e={now=0,timers={},next_timer=0,logs={},hp=options.hp or 100,buff=false,add_calls=0,remove_calls=0,spawn_calls=0,original_calls=0,remove_requested=false,npc_removed=false}
 local original=function(target,hit,extra)e.original_calls=e.original_calls+1;check(extra=='sentinel','forwarding changed');return 'original'end
 e.shared={OnHit=original,Other='keep'}
 player={id=99,this={id='player-wuid'},Client=e.shared,actor={},soul={},player={},GetWorldPos=function()return{x=0,y=0,z=0}end}
 e.player=player
 player.actor={GetMaxHealth=function()return 100 end,IsDead=function()return e.hp<=0 end,GetHeadDir=function()return{x=0,y=1,z=0}end}
 player.soul={GetState=function(_,key)check(key=='health','unrelated state read');return e.hp end,
  HasBuffDebug=function(_,id)check(id=='44e1ccc9-9252-48a9-922d-2ae4523c69a3','wrong buff');if options.unknown_baseline then return nil end;if options.preexisting then return true end;return e.buff end,
  AddBuff=function()e.add_calls=e.add_calls+1;e.buff=not options.no_presence;if options.bad_instance then return nil end;return 'owned-instance'end,
  RemoveBuff=function(_,id)check(id=='owned-instance','wrong buff removed');check(not e.npc or e.npc_removed,'protection removed before hostile');e.remove_calls=e.remove_calls+1;if options.remove_fails then error('failed')end;e.buff=false end,
  DealDamage=function()error('probe must never directly damage/heal player')end}
 player.player.IsLockedToOpponent=function(_,id)check(e.npc and id==e.npc.id,'wrong lock target');if options.response=='lock_unknown' then return nil end;return e.now>1 and (not options.no_attack or options.response=='locked') end
 System={GetCurrTime=function()return e.now end,LogAlways=function(s)check(#s<4000,'native log exceeds bound');e.logs[#e.logs+1]=s end,
  GetEntity=function(id)if id==99 then return e.player elseif e.npc and e.npc.id==id and not e.npc_removed then return e.npc end end,
  GetEntityByName=function(name)if e.npc and e.npc.name==name and not e.npc_removed then return e.npc end end}
 Script={SetTimerForFunction=function(delay,name,data)if options.timer_fail then return nil end;e.next_timer=e.next_timer+1;e.timers[e.next_timer]={at=e.now+delay/1000,name=name,data=data};return e.next_timer end,KillTimer=function(id)e.timers[id]=nil end}
 XGenAIModule={GetBrainVariable=function(id,key)check(not options.mode,'provocation polled an optional player brain variable');check(id=='player-wuid' and key=='hitReaction','unknown brain read');if not options.brain or e.now<1 then return nil end;return{attacker=options.wrong_attacker and 'other-wuid' or 'npc-wuid',hitStrength=options.healing and 1 or 5}end}
 MineCome={_gameplay_combat_fixture={}}
 MineCome.GameplayCombatFixtureBegin=function(r,duration,x,y,z,mode)
  check(r==run and duration==15000 and y==2 and mode==(options.mode or 'hostile'),'fixture bounds changed');check(e.buff,'hostile spawned before verified protection')
  e.spawn_calls=e.spawn_calls+1;if options.spawn_refused then return false,'fixture_combat_api_missing'end
  e.npc={id=1,this={id='npc-wuid'},name='MineComeCombat_'..run..'_fixture',soul={}}
  if options.mode then
   e.npc.actor={GetMaxHealth=function()return 100 end}
   e.npc.soul.GetState=function()return 100-35*options.applied() end
   e.npc.soul.HasScriptContext=function(_,name)return options.applied()>0 and name=='crime_interrupt'..options.response end
   e.npc.soul.IsInCombatDanger=function()return options.response=='hostile' or options.applied()>0 and options.response=='danger_only'end
  end
  e.fixture={run=r,mode=mode,entity=e.npc,name=e.npc.name,soul=e.npc.soul};MineCome._gameplay_combat_fixture.active=e.fixture;return true
 end
 MineCome.GameplayCombatFixtureEnd=function(r)
  check(r==run,'foreign fixture ended');e.remove_requested=true
  if not e.fixture then return false end
  if not options.remove_delayed and not options.stuck_hostile then e.remove_npc()end
  return true
 end
 function e.remove_npc()
  e.npc_removed=true;e.fixture.removed=true;e.fixture.path_restored=true;MineCome._gameplay_combat_fixture.active=nil;MineCome._gameplay_combat_fixture.last=e.fixture
 end
 dofile(MINECOME_MODULE_PATH)
 function e.step()
  local id,t
  for i,v in pairs(e.timers)do if not t or v.at<t.at then id,t=i,v end end
  check(id~=nil,'expected timer');e.timers[id]=nil;e.now=t.at
  if e.npc and not e.npc_removed and not e.hit and e.now>=1 and not options.no_attack then
   e.hit=true;e.hp=90
   if not options.no_callback then
    local h={target=player,targetId=99,shooter=options.wrong_attacker and {} or e.npc,shooterId=options.wrong_attacker and 2 or 1,damage=10}
    check(player.Client.OnHit(player,h,'sentinel')=='original','callback return lost')
   end
  end
  if e.remove_requested and options.remove_delayed and not options.stuck_hostile and not e.npc_removed then e.remove_npc()end
  _G[t.name](t.data)
 end
 function e.drain()for i=1,220 do if not next(e.timers)then return end;e.step()end;error('unbounded timer')end
 function e.result()return MineCome._combat_retaliation_probe.last end
 return e
end
local e=setup({remove_delayed=true});check(MineCome.GameplayRetaliationProbe(run),'valid begin refused');check(e.spawn_calls==0 and e.buff,'hostile spawned synchronously');check(e.shared.OnHit==e.player.Client.OnHit or e.shared.Other=='keep','shared table mutated');e.drain()
local p=e.result();check(p.completed and p.before==100 and p.after==90 and p.health_loss_observed and p.matching_damage_callback,'real attack evidence incomplete')
check(p.callback_count==1 and e.original_calls==1 and p.lock_seen and p.lock_before==false,'callback/lock observation missing')
check(p.fixture_removed and p.buff_removed and p.callback_restored and e.remove_calls==1 and e.player.Client==e.shared and not next(e.timers),'normal cleanup incomplete')
check(e.now>=10 and e.now<20 and not MineCome._combat_retaliation_probe.active,'deadline/terminal differs')
check(MineCome.GameplayRetaliationEnd(run) and e.remove_calls==1,'terminal end not idempotent')
e=setup({no_attack=true});check(MineCome.GameplayRetaliationProbe(run),'no-attack begin');e.drain();p=e.result()
check(p.completed and not p.health_loss_observed and not p.matching_damage_callback and not p.brain_attack_observed and not p.lock_seen,'absence overstated attack')
e=setup({no_callback=true,brain=true});check(MineCome.GameplayRetaliationProbe(run),'brain begin');e.drain();p=e.result()
check(p.completed and p.callback_count==0 and p.brain_attack_observed and p.brain_attacker_matches and p.brain_strength==5,'source-backed brain observation missing')
for _,options in ipairs({{no_callback=true,brain=true,healing=true},{no_callback=true,brain=true,wrong_attacker=true},{wrong_attacker=true}})do
 e=setup(options);check(MineCome.GameplayRetaliationProbe(run),'negative attribution begin');e.drain();p=e.result()
 check(p.completed and not p.brain_attack_observed and not p.matching_damage_callback,'healing/foreign hit attributed as NPC attack')
end
for _,options in ipairs({{preexisting=true},{unknown_baseline=true},{hp=90}})do
 e=setup(options);check(not MineCome.GameplayRetaliationProbe(run),'malformed/foreign baseline admitted');p=e.result()
 check(e.spawn_calls==0 and e.add_calls==0 and e.remove_calls==0 and not p.completed,'baseline refusal mutated state')
end
e=setup({no_presence=true});check(MineCome.GameplayRetaliationProbe(run),'presence begin');e.drain();p=e.result()
check(not p.completed and e.spawn_calls==0 and p.buff_removed,'unconfirmed protection allowed hostile')
e=setup({bad_instance=true});check(not MineCome.GameplayRetaliationProbe(run),'unknown instance admitted');p=e.result()
check(e.spawn_calls==0 and not p.buff_removed and e.remove_calls==0 and p.callback_restored,'unknown instance removal fabricated')
e=setup({spawn_refused=true});check(MineCome.GameplayRetaliationProbe(run),'preflight begin');e.drain();p=e.result()
check(not p.completed and p.buff_removed and p.fixture_removed and e.remove_calls==1,'fixture preflight leaked protection')
e=setup({remove_fails=true});check(MineCome.GameplayRetaliationProbe(run),'remove-fail begin');e.drain();p=e.result()
check(not p.completed and p.fixture_removed and not p.buff_removed and e.remove_calls==1,'buff removal failure hidden')
e=setup({stuck_hostile=true});check(MineCome.GameplayRetaliationProbe(run),'stuck-hostile begin');e.drain();p=e.result()
check(not p.completed and not p.fixture_removed and not p.buff_removed and e.remove_calls==0 and e.buff and e.now<20,'hostile cleanup removed protection or became unbounded')
e=setup();check(MineCome.GameplayRetaliationProbe(run),'early-cancel begin');check(MineCome.GameplayRetaliationEnd(run),'early cancel failed');p=e.result()
check(not p.completed and e.spawn_calls==0 and p.buff_removed and p.callback_restored and not next(e.timers),'early cancel leaked state')
e=setup();check(MineCome.GameplayRetaliationProbe(run),'identity begin');e.step();player.this.id='replacement';e.drain();p=e.result()
check(not p.completed and p.fixture_removed and not p.buff_removed and e.remove_calls==0,'changed player got cleanup mutation')
e=setup();check(MineCome.GameplayRetaliationProbe(run),'callback ownership begin');e.step();local foreign={OnHit=e.shared.OnHit};player.Client=foreign;e.drain();p=e.result()
check(not p.completed and not p.callback_restored and player.Client==foreign and p.buff_removed,'foreign callback overwritten')
e=setup({timer_fail=true});check(not MineCome.GameplayRetaliationProbe(run),'missing timer admitted');p=e.result()
check(e.spawn_calls==0 and p.buff_removed and p.callback_restored,'timer failure cleanup incomplete')
-- Exercise the actual fixture selection, ray and duplicate assertion.
-- The actor and the receiving engine APIs are simulations.
for _,case in ipairs({'Attack','Report','Flee','danger_only','quiet','wrong_run','busy','unrelated','miss','hostile','locked','lock_unknown','failed','replayed'})do
 local mode=case=='Report' and 'crime_guard' or 'crime_civilian'
 local calls,started,ended,applied=0,0,0,0
 local s=setup({no_attack=true,mode=mode,response=case,applied=function()return applied end})
 local c={run=case=='wrong_run' and string.rep('e',32) or run,sequence=12,hit_ack=case=='busy' and 1 or 0,samples={}}
 MineCome._gameplay_combat={active=c}
 dofile((MINECOME_MODULE_PATH:gsub('combat_retaliation_probe%.lua$','combat_native_probe.lua')))
 MineCome.GameplayMovementBegin=function(r,limit)
  check(r==run and limit==10000 and s.now>=1.5 and s.buff,'unguarded provocation')
  started=started+1
  local a={entity=case=='unrelated' and {} or s.npc,soul=s.npc.soul,id=1,alive=true,token=4,
   x=case=='miss' and 2 or 0,y=2,z=0,width=.6,height=1.8}
  c.samples[c.sequence]={actors={[4]=a}}
  return true
 end
 MineCome.GameplayMovementCombatView=function()
  return {origin={x=0,y=0,z=1.6},direction={x=0,y=1,z=0}}
 end
 MineCome.GameplayMovementEnd=function(r)check(r==run,'ended unrelated session');ended=ended+1;return true end
 MineCome.GameplayCombatHit=function(r,i,token,seq,amount,ox,oy,oz,x,y,z)
  check(r==run and i==1 and token==4 and seq==12 and amount==.35 and s.buff and
   ox==0 and oy==0 and oz==1.6 and x==0 and y==1.7 and z==1.6,'unchecked strike')
  calls=calls+1
  if case=='failed' then return false end
  if calls==1 or case=='replayed' then applied=applied+1 end
  c.last_hit={result='damaged'};c.hit_ack=1
  return true
 end
 check(not MineCome.GameplayRetaliationProbe(run,'untrusted') and s.add_calls==0,'arbitrary fixture admitted')
 if case=='busy' or case=='wrong_run' then
  check(not MineCome.GameplayRetaliationProbe(run,mode) and s.add_calls==0,'unowned combat admitted')
 else
  check(MineCome.GameplayRetaliationProbe(run,mode),'guarded begin refused')
  s.step();check(s.npc and s.fixture.mode==mode,'wrong neutral fixture')
  s.drain()
  local w=s.result()
  check(w.fixture_removed and w.buff_removed and w.callback_restored and ended==started and
   started<=1 and not next(s.timers),'cleanup after '..case)
  if case=='unrelated' or case=='hostile' or case=='miss' or case=='locked' or case=='lock_unknown' then
   check(not w.completed and calls==0,'wrong actor attacked')
  elseif case=='failed' or case=='replayed' then
   check(not w.completed and not w.hit,'ambiguous hit claimed')
  else
   check(w.completed and w.hit and w.hit.before==100 and w.hit.after==65 and calls==2 and applied==1,'duplicate hit')
   local responds=case=='Attack' or case=='Flee' or case=='Report'
   check((w.reaction or '')==(responds and case or ''),'unproved reaction')
   check(w.alerted==(case=='danger_only'),'alert mistaken for reaction')
  end
 end
end
-- Town mode is opt-in. No world actor may be selected as the strike target
-- or receive a scripted report. Each guard exposes read-only observations.
for _,case in ipairs({'Attack','Arrest','route_only','different_source','different_guard','early_attack',
 'busy','prior_link','distant','not_authority','replacement','new_wuid','disappeared','bad_links','nearest'})do
 local applied=0
 local s=setup({mode='town_civilian',response='Report',no_attack=true,applied=function()return applied end})
 local guards,by_id={},{}
 local function guard(i,d)
  local g={id=100+i,class='NPC',this={id='g'..i},actor={},soul={}}
  function g:GetRawId()return self.id end
  function g:GetName()return 'guard_'..i end
  function g:GetWorldPos()return {x=d,y=2,z=0} end
  function g.actor:IsDead()return false end
  function g.actor:IsUnconscious()return false end
  function g.soul:IsInCombatDanger()return false end
  function g.soul:HasScriptContext(k)
   if k=='crime_isAuthority' then return case~='not_authority' end
   if k=='crime_interruptAttack' and case=='busy' then return true end
   local intervenes=i==(case=='different_guard' and 2 or 1) and applied>0 and (s.now>=2.4 or case=='early_attack')
   return intervenes and k==(case=='Arrest' and 'crime_interruptArrest' or 'crime_interruptAttack')
  end
  guards[#guards+1]=g;by_id[g.id]=g
 end
 if case=='different_guard' then guard(2,6) end
 if case=='nearest' then for i=12,2,-1 do guard(i,i+7) end end
 guard(1,case=='distant' and 25 or 7)
 local get=System.GetEntity
 System.GetEntity=function(id)
  if applied>0 and id==101 and s.now>=2.3 then
   if case=='replacement' then return {id=id,this={id='g1'}} end
   if case=='disappeared' then return nil end
   if case=='new_wuid' then by_id[id].this.id='replacement' end
  end
  return by_id[id] or get(id)
 end
 System.GetEntitiesInSphere=function(pos,radius)
  check(pos.y==2 and radius==24 and s.spawn_calls==0,'unbounded or late guard search')
  return guards
 end
 XGenAIModule.FindLinks=function(id,key)
  check(key=='crime_reportSource' and id:match('^g%d+$'),'wrong relation or source')
  if case=='bad_links' then return nil end
  if case=='prior_link' then return {'other'} end
  if applied>0 and s.now>=2.1 and id=='g1' then return {case=='different_source' and 'other' or 'npc-wuid'} end
  return {}
 end
 local spawn=MineCome.GameplayCombatFixtureBegin
 MineCome.GameplayCombatFixtureBegin=function(...)
  local ok=spawn(...)
  s.npc.GetWorldPos=function()return {x=0,y=2,z=0}end
  local has=s.npc.soul.HasScriptContext
  s.npc.soul.HasScriptContext=function(self,k)
   if k=='crime_interruptReport_reporting' then return case~='route_only' and applied>0 and s.now>=2.6 end
   return has(self,k)
  end
  return ok
 end
 MineCome._gameplay_combat={active={run=run,hit_ack=0}}
 MineCome.GameplayMovementBegin=function()return true end
 MineCome.GameplayMovementEnd=function()return true end
 MineCome.GameplayCombatFixtureStrike=function(id,result,fixture)
  check(id==run and fixture==s.fixture and fixture.entity==s.npc and applied==0 and s.buff,'foreign victim')
  applied=1;result.before=100;result.after=65;result.duplicate_after=65;result.hit_result='damaged'
 end
 local started=MineCome.GameplayRetaliationProbe(run,'town_civilian')
 if case=='distant' or case=='not_authority' then
  check(not started and s.spawn_calls==0 and s.add_calls==0,'missing authority did not block setup')
 else check(started,'town begin refused') end
 s.drain()
 local w=s.result()
 check(w.fixture_removed and w.buff_removed and w.callback_restored and not next(s.timers) and
  not w.guards and s.now<11,'town cleanup failed '..case)
 if case=='distant' or case=='not_authority' or case=='busy' or case=='prior_link' or case=='bad_links' then
  check(not w.completed and applied==0,'unproved baseline admitted '..case)
 else
  check(w.completed and applied==1 and s.now>=10 and w.reaction=='Report','town measurement missing '..case)
  local positive=case=='Attack' or case=='Arrest' or case=='nearest'
  check((w.guard_evidence~=nil)==positive,'wrong guard outcome '..case)
  if positive then
   local g=w.guard_evidence
   check(g.raw==101 and g.name=='guard_1' and g.distance==7 and g.elapsed>w.strike_at and
    g.action==(case=='Arrest' and 'Arrest' or 'Attack') and w.guard_link_seen and w.guard_reporting_seen,
    'linked intervention missing')
   check(w.neutral_guards==(case=='nearest' and 8 or 1) and
    s.logs[#s.logs]:find('"guard_action":"'..g.action..'"',1,true),'guard evidence missing from receipt')
  end
 end
end
print('PASS bounded hostile retaliation observation: '..checks..' checks; simulated engine, not incoming gameplay proof')
