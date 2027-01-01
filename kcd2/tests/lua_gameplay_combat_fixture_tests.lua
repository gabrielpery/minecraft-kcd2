local entities,names,timers={}, {}, {};local spawn_mode='entity';local host_mode='normal';local calls=0;local logs={};local defer_remove=false
local run=string.rep('a',32);local last_entity,last_params;local profiles,weapons,spawns=0,0,0;local profile_mode='normal'
local expected_preset='10101010-c8cb-81dd-40f1-2f0554804f83';local weapon_count,ammo_count=1,80;local draws,switches=0,0;local stats,skills={},{}
local function check(v,m)if not v then error(m,2)end end
player={id=99,GetWorldPos=function()return{x=0,y=0,z=0}end,GetAngles=function()return{x=0,y=0,z=0}end}
local original_find=function(id)return{Pos={x=id,y=88,z=99}}end
PathfindDebugUtils={FindDataTable=original_find,GetNPCSpeed=function()return 'walk'end,Data={untouched=true}}
System={GetEntity=function(id)check(type(id)=='number','invalid handle lookup');return entities[id]end,GetEntityByName=function(name)return names[name]end,RemoveEntity=function(id)calls=calls+1;if defer_remove then return end;local e=entities[id];if e then names[e.name]=nil;entities[id]=nil end end,LogAlways=function(s)logs[#logs+1]=s end}
System.SpawnEntity=function(params)
 spawns=spawns+1
 check(params.class=='SmartObjectHolder' and params.ClassName==nil and params.Name==nil and params.Properties==nil,'holder did not use System spawn schema')
 check(params.name==('MineComeCombat_'..run..'_fixture_host'),'wrong holder name')
 check(params.properties.guidSmartObjectType=='06d77d74-922b-4816-b376-043fab4e87f4' and params.properties.bSaved_by_game==false,'holder template/properties not supplied before spawn')
 check(params.position.x==0 and params.position.y==6 and params.position.z==0,'holder spawn position differs')
 check(params.orientation.x==0 and params.orientation.y==1 and params.orientation.z==0,'holder spawn orientation differs')
 local h={id=2,name=params.name,class='SmartObjectHolder',Properties=params.properties,GetName=function(self)return self.name end}
 if host_mode=='missing_properties' then h.Properties=nil elseif host_mode=='default_template' then h.Properties={guidSmartObjectType='DEF0005E-0000-0000-0000-DEF00000005E'}end
 entities[2]=h;names[h.name]=h;return h
end
Script={SetTimerForFunction=function(_,name,data)local id=name=='MineCome_CombatFixtureSample' and 2 or 1;timers[id]=data;return id end,KillTimer=function(id)timers[id]=nil end}
XGenAIModule={SpawnEntity=function(params)
 spawns=spawns+1;last_params=params
 check(params.ClassName=='NPC' and (params.SharedSoulGuid=='88bee0ec-f164-4282-ae1e-6576a76b9bac' or params.SharedSoulGuid=='d2a3c045-2d43-491c-80a4-96137fcb99de' or params.SharedSoulGuid=='b9eb13a6-19ce-47d2-84d0-e412471cfbf6' or
  params.SharedSoulGuid=='4252d32a-9a2a-b7b5-6d31-7f9e4720f585' or params.SharedSoulGuid=='433f92b2-6f62-2e71-f68c-c6947b685480' or
  params.SharedSoulGuid=='b9786084-40a0-411a-9f47-a5572435226f'),'nonofficial test fixture')
 local e={id=1,name=params.Name,class='NPC',soul={SetStatLevelDebug=function(_,key,value)stats[key]=value end,SetSkillLevelDebug=function(_,key,value)skills[key]=value end},actor={},GetName=function(self)return self.name end};entities[1]=e;names[e.name]=e;last_entity=e
 e.actor.EquipWeaponPreset=function(_,preset)check(entities[1]==e and names[e.name]==e and e~=player,'unowned weapon mutation');check(preset==expected_preset,'wrong hostile preset');weapons=weapons+1 end
 local melee={['65a211bd-2c7e-40a8-984f-66c8730444e4']=1,['55f81ddb-7c17-41c5-a17c-c9948766c1c8']=1,['9aa773b1-ede0-4ff5-bbd8-2595b36c8a1a']=1,['a8eb10aa-84eb-416f-8ed2-46d909a26552']=1}
 local function is_ammo(class)return class=='ad6f0f01-aec4-44d1-982c-1210eb01b74a' or class=='166b4c7b-5e17-48db-bf0d-02f24eacdcbf'end
 e.inventory={GetCountOfClass=function(_,class)if melee[class]~=nil then return melee[class]end;if is_ammo(class)then return ammo_count end;check(class=='9e31a288-7de0-4c0d-81cd-5cf00548d2d5' or class=='b4a0b9c9-bf92-4cce-ad43-f20f57c892b9' or class=='b77f912a-042b-47ca-8f42-5fddbcad3763','unexpected weapon readback');return weapon_count end,DeleteItemOfClass=function(_,class,count)check(melee[class]==1 and count==1 and entities[1]==e and names[e.name]==e,'foreign/unexpected item deletion');if spawn_mode~='remove_failed' then melee[class]=0 end end}
 e.inventory.FindItem=function(_,class)check(is_ammo(class),'unexpected ammo lookup');return 'ownedAmmo'end
 e.actor.EquipInventoryItem=function(_,item)check(item=='ownedAmmo' and entities[1]==e and names[e.name]==e,'unowned ammo equip')end
 e.human={DrawWeapon=function()check(entities[1]==e and names[e.name]==e,'unowned weapon draw');draws=draws+1 end,ToggleWeaponSet=function(_,index)check(index==1 and entities[1]==e and names[e.name]==e,'wrong ranged set/owner');switches=switches+1 end}
 if spawn_mode=='no_weapon' then e.actor.EquipWeaponPreset=nil end
 if spawn_mode=='no_inventory' then e.inventory=nil elseif spawn_mode=='no_draw'then e.human.DrawWeapon=nil elseif spawn_mode=='no_switch'then e.human.ToggleWeaponSet=nil elseif spawn_mode=='no_remove'then e.inventory.DeleteItemOfClass=nil end
 if spawn_mode=='nil' then return nil elseif spawn_mode=='false' then return false elseif spawn_mode=='throw' then error('native return failed')elseif spawn_mode=='invalid_actor' then e.class='Other';return false elseif spawn_mode=='handle'then return e.id end;return e
end}
CombatDebug={SetSkillProfile=function(e,level)
 check(entities[e.id]==e and names[e.name]==e and e~=player,'unowned profile mutation');check(level==1,'hostile fixture not novice');profiles=profiles+1
 if profile_mode=='throw' then error('profile setup failed')elseif profile_mode=='replace'then entities[e.id]={id=e.id,name=e.name,class='NPC',soul={},actor={}};names[e.name]=entities[e.id]end
end}
MineCome={};dofile(MINECOME_MODULE_PATH)
do
 local now,hp=1,100
 System.GetCurrTime=function()return now end
 check(MineCome.GameplayCombatFixtureBegin(run,5000,0,2,0),'reaction target spawn failed')
 local target=last_entity
 target.GetWorldPos=function()return{x=now,y=2,z=0}end
 target.GetBonePos=function(_,name)return{x=now,y=2,z=(name=='Head' and 1.6 or 1.3)-(hp<100 and .15 or 0)}end
 target.soul.GetState=function(_,name)check(name=='health','unknown observation');return hp end
 check(not MineCome.GameplayCombatFixtureObserve('wrong') and MineCome.GameplayCombatFixtureObserve(run),'sample owner binding failed')
 check(not MineCome.GameplayCombatFixtureObserve(run),'duplicate observer')
 local first=timers[2];local before=#logs
 local function tick()
  local data=timers[2];timers[2]=nil;now=now+.025;MineCome_CombatFixtureSample(data)
 end
 for i=1,22 do tick()end
 check(#logs==before,'idle samples escaped without a hit')
 hp=65;tick();check(#logs==before+17 and logs[#logs]:find('"hp":65',1,true),'missing bounded pre-hit samples')
 check(logs[#logs]:find('"head":[0.000000,0.000000,1.450000]',1,true),'motion must be root relative')
 MineCome_CombatFixtureSample(first);check(#logs==before+17,'replayed timer')
 for i=1,45 do if timers[2]then tick()end end
 check(not timers[2] and timers[1] and hp==65,'observation did not finish independently')
 check(MineCome.GameplayCombatFixtureEnd(run) and next(timers)==nil,'observation cleanup failed')
 check(MineCome.GameplayCombatFixtureBegin(run,5000,0,2,0),'second observation target failed')
 last_entity.GetBonePos=target.GetBonePos;last_entity.soul.GetState=target.soul.GetState
 check(MineCome.GameplayCombatFixtureObserve(run),'observer did not re-arm')
 local pending=timers[2]
 check(MineCome.GameplayCombatFixtureEnd(run) and next(timers)==nil,'live sample timer leaked')
 MineCome_CombatFixtureSample(pending);check(next(timers)==nil,'stale observation restarted')
end
for _,mode in ipairs({'entity','handle'})do
 spawn_mode=mode;check(MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0),'valid spawn rejected')
 local destination=PathfindDebugUtils.FindDataTable(1);check(destination.Pos.x==0 and destination.Pos.y==2,'fixture did not hold own destination')
 check(PathfindDebugUtils.FindDataTable(55).Pos.x==55 and PathfindDebugUtils.Data.untouched,'unowned path or global Data changed')
 check(MineCome.GameplayCombatFixtureEnd(run),'cleanup failed');check(next(entities)==nil and next(timers)==nil,'owned entity/timer leaked')
 check(PathfindDebugUtils.FindDataTable==original_find,'original path function not restored')
end
for _,mode in ipairs({'nil','false','throw'})do spawn_mode=mode;local ok=MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0);check(not ok,'uncertain spawn accepted');check(next(entities)==nil and next(timers)==nil,'uncertain but identifiable spawn leaked');check(logs[#logs]:match('"removed":true'),'actual cleanup not recorded')end
spawn_mode='invalid_actor';local before=calls;check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0),'wrong named class adopted');check(calls==before,'unowned actor deleted');check(logs[#logs]:match('cleanup_unconfirmed') and logs[#logs]:match('"removed":false'),'unknown entity claimed removed');entities={};names={}
spawn_mode='entity';check(MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0),'spawn failed');local old=last_entity;local replacement={id=1,name=old.name,class='NPC',actor={},soul={}};entities[1]=replacement;names[old.name]=replacement;before=calls
check(not MineCome.GameplayCombatFixtureEnd(run),'replacement cleanup reported success');check(calls==before,'replacement actor removed')
entities={};names={};check(MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0),'expiry fixture failed');local data=timers[1];timers[1]=nil;MineCome_CombatFixtureExpire(data);check(next(entities)==nil,'expiry leaked actor')
-- Actual engine deletion completes on a later update. Stop queues one removal,
-- polls owned identity, then emits terminal only after both lookups disappear.
defer_remove=true;check(MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0),'deferred fixture failed');before=calls;local log_count=#logs
check(MineCome.GameplayCombatFixtureEnd(run),'deferred cleanup was treated as failure');check(calls==before+1 and #logs==log_count,'premature terminal or repeated remove')
check(MineCome.GameplayCombatFixtureEnd(run),'idempotent pending cleanup failed');check(calls==before+1,'pending removal retried')
local pending=timers[1];timers[1]=nil;MineCome_CombatFixtureCleanupTick(pending);check(#logs==log_count,'pending actor declared removed')
entities={};names={};pending=timers[1];timers[1]=nil;MineCome_CombatFixtureCleanupTick(pending)
check(logs[#logs]:match('"removed":true') and next(timers)==nil,'deferred disappearance unconfirmed')
-- Bounded polling cannot erase an actor which has replaced the original ID.
check(MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0),'replacement pending fixture failed');check(MineCome.GameplayCombatFixtureEnd(run),'pending end failed');before=calls
old=last_entity;replacement={id=1,name=old.name,class='NPC',actor={},soul={}};entities[1]=replacement;names[old.name]=replacement
pending=timers[1];timers[1]=nil;MineCome_CombatFixtureCleanupTick(pending)
check(calls==before and logs[#logs]:match('cleanup_unconfirmed'),'replacement deleted or concealed during cleanup')
-- A later module reload/End may confirm eventual deletion after old evidence.
entities={};names={};check(MineCome.GameplayCombatFixtureEnd(run),'late disappearance not refreshed');check(logs[#logs]:match('"removed":true'),'late cleanup unconfirmed')
defer_remove=false;check(MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0),'path ownership fixture failed')
local other_find=function()return{Pos={x=77,y=77,z=77}}end;PathfindDebugUtils.FindDataTable=other_find
check(not MineCome.GameplayCombatFixtureEnd(run),'lost path ownership reported restored')
check(PathfindDebugUtils.FindDataTable==other_find and logs[#logs]:match('"path_restored":false'),'third-party path function overwritten')
PathfindDebugUtils.FindDataTable=original_find
-- Hostile mode is explicit and uses the official basic-AI enemy, retaining
-- perception and native AI while avoiding every path-follower override.
local path_before=PathfindDebugUtils;PathfindDebugUtils=nil
before=profiles;local before_weapons=weapons
check(MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0,'hostile'),'hostile fixture rejected without unrelated path API')
check(last_params.SharedSoulGuid=='d2a3c045-2d43-491c-80a4-96137fcb99de' and last_params.PercepDestinationrObjectAI==nil and last_params.PerceptibleObjectAI==nil,'hostile perception disabled or wrong soul')
check(last_params.Rot.x==0 and last_params.Rot.y==0 and math.abs(last_params.Rot.z-math.pi)<.00001,'hostile enemy not facing player')
check(profiles==before+1 and weapons==before_weapons+1 and logs[#logs]:match('"mode":"hostile"'),'hostile setup/receipt incomplete')
check(PathfindDebugUtils==nil,'hostile fixture installed path wrapper');check(MineCome.GameplayCombatFixtureEnd(run),'hostile cleanup failed')
check(next(entities)==nil and next(timers)==nil and logs[#logs]:match('"path_restored":true'),'hostile resources leaked')
for mode,guid in pairs({crime_civilian='4252d32a-9a2a-b7b5-6d31-7f9e4720f585',crime_guard='433f92b2-6f62-2e71-f68c-c6947b685480',
 town_civilian='b9786084-40a0-411a-9f47-a5572435226f'})do
 check(MineCome.GameplayCombatFixtureBegin(run,15000,0,2,0,mode),'neutral actor refused')
 check(last_params.SharedSoulGuid==guid and last_params.PercepDestinationrObjectAI==nil and
  last_params.PerceptibleObjectAI==nil and PathfindDebugUtils==nil,'wrong neutral soul or disabled perception')
 check(MineCome.GameplayCombatFixtureEnd(run) and next(entities)==nil and next(timers)==nil,'neutral actor leaked')
end
PathfindDebugUtils=path_before
local combat_before=CombatDebug;CombatDebug=nil;before=spawns
check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0,'hostile'),'missing combat API admitted')
check(spawns==before and next(timers)==nil,'missing API mutated state');CombatDebug=combat_before
check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0,'unknown') and spawns==before,'invalid fixture mode mutated state')
spawn_mode='no_weapon';before=profiles;before_weapons=weapons
check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0,'hostile'),'missing owned weapon API admitted')
check(profiles==before and weapons==before_weapons and next(entities)==nil and next(timers)==nil,'post-spawn API failure mutated profile or leaked fixture')
spawn_mode='entity';profile_mode='throw';before_weapons=weapons
check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0,'hostile'),'partial profile exception admitted')
check(weapons==before_weapons and next(entities)==nil and next(timers)==nil,'profile failure continued setup or leaked fixture')
profile_mode='replace';before_weapons=weapons;before=calls
check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0,'hostile'),'replacement during profile admitted')
check(weapons==before_weapons and calls==before and logs[#logs]:match('cleanup_unconfirmed'),'replacement mutated or deleted')
entities={};names={};profile_mode='normal';check(MineCome.GameplayCombatFixtureEnd(run),'late hostile removal unconfirmed')
-- The extra holder API is required only for ranged fixtures and is checked
-- before arming a timer or spawning either resource.
local system_spawn=System.SpawnEntity;System.SpawnEntity=nil;before=spawns
check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,6,0,'hostile_bow'),'missing holder API admitted')
check(spawns==before and next(timers)==nil,'missing holder API mutated state')
check(MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0,'hostile'),'holder API leaked into melee requirements')
check(MineCome.GameplayCombatFixtureEnd(run),'melee without holder API failed cleanup');System.SpawnEntity=system_spawn
-- Armed fixtures retain real native AI. The bow has verified inventory ammo,
-- meets its official stat requirements and requests the ranged weapon set.
expected_preset='9b042396-e438-4a79-ab9d-138c12cda0a6';before=draws;local switches_before=switches
check(MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0,'hostile_sword'),'sword rejected')
check(draws==before+1 and switches==switches_before and logs[#logs]:match('"weapon_count":1') and logs[#logs]:find(expected_preset,1,true),'sword preset/draw/readback missing')
check(MineCome.GameplayCombatFixtureEnd(run),'sword cleanup failed')
expected_preset='540bab62-09ea-41a9-bc44-e30a8cf98d56';before=draws
check(MineCome.GameplayCombatFixtureBegin(run,1000,0,6,0,'hostile_bow'),'bow rejected')
check(draws==before+1 and switches==switches_before+1 and stats.strength==22 and stats.agility==22 and stats.courage==30 and skills.marksmanship==22,'bow ranged selection/stats/draw missing')
check(logs[#logs]:match('"ammo_count":80') and logs[#logs]:match('"ranged_set_requested":true') and logs[#logs]:find(expected_preset,1,true),'bow inventory receipt incomplete')
check(logs[#logs]:match('"host_template_verified":true') and logs[#logs]:find('06d77d74-922b-4816-b376-043fab4e87f4',1,true),'actual holder template proof missing')
check(PathfindDebugUtils.FindDataTable==original_find and MineCome.GameplayCombatFixtureEnd(run),'bow AI or cleanup changed')
check(logs[#logs]:match('"host_removed":true'),'owned holder disappearance not recorded')
for _,missing in ipairs({'missing_properties','default_template'})do
 host_mode=missing;before=spawns;local prior_profiles=profiles
 local ok,reason=MineCome.GameplayCombatFixtureBegin(run,1000,0,6,0,'hostile_bow')
 check(not ok and reason=='host_template_unconfirmed','missing/wrong actual holder template accepted')
 check(spawns==before+1 and profiles==prior_profiles,'NPC created before actual holder template readback')
 check(next(entities)==nil and next(timers)==nil and logs[#logs]:match('"host_removed":true'),'failed holder template leaked owned resources')
 check(logs[#logs]:match('"host_template_verified":false'),'failed template claimed verified')
end
host_mode='normal'
before=spawns
for _,point in ipairs({2,5.49,8.01})do check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,point,0,'hostile_bow'),'bow unsafe range accepted')end
check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,6,0,'hostile_sword') and not MineCome.GameplayCombatFixtureBegin(run,1000,0,6,0,'hostile'),'armed range leaked to melee')
check(spawns==before,'invalid range spawned fixture')
for _,missing in ipairs({'no_inventory','no_draw','no_switch','no_remove'})do
 spawn_mode=missing;before=profiles;before_weapons=weapons
 check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,6,0,'hostile_bow'),'missing bow API accepted')
 check(profiles==before and weapons==before_weapons and next(entities)==nil and next(timers)==nil,'missing API setup or cleanup failed')
end
spawn_mode='entity'
spawn_mode='remove_failed';before=draws;switches_before=switches
check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,6,0,'hostile_bow'),'failed melee removal accepted')
check(draws==before and switches==switches_before and next(entities)==nil and next(timers)==nil,'failed melee removal drew or leaked fixture');spawn_mode='entity'
for _,missing in ipairs({'weapon','ammo'})do
 weapon_count=missing=='weapon' and 0 or 1;ammo_count=missing=='ammo' and 0 or 80;before=draws;switches_before=switches
 check(not MineCome.GameplayCombatFixtureBegin(run,1000,0,6,0,'hostile_bow'),'empty bow inventory accepted')
 check(draws==before and switches==switches_before and next(entities)==nil and next(timers)==nil,'incomplete bow drew weapon or leaked')
end
weapon_count=1;ammo_count=80;expected_preset='10101010-c8cb-81dd-40f1-2f0554804f83'
expected_preset='1a5e4d64-f240-4596-b0c6-49e11c047468';ammo_count=65;before=draws;switches_before=switches
check(MineCome.GameplayCombatFixtureBegin(run,1000,0,6,0,'hostile_crossbow'),'crossbow rejected')
check(draws==before+1 and switches==switches_before+1 and logs[#logs]:match('"ammo_count":65') and logs[#logs]:match('"melee_items_removed":true') and logs[#logs]:match('"ammo_equip_requested":true'),'crossbow native equipment proof missing')
check(MineCome.GameplayCombatFixtureEnd(run),'crossbow cleanup failed');expected_preset='10101010-c8cb-81dd-40f1-2f0554804f83';ammo_count=80
-- Each separately-owned resource must clean up even if its peer was replaced.
-- Exercise both immediate and deferred engine deletion in both directions.
for _,deferred in ipairs({false,true})do
 for _,replaced_id in ipairs({1,2})do
  expected_preset='1a5e4d64-f240-4596-b0c6-49e11c047468';ammo_count=65;defer_remove=deferred
  check(MineCome.GameplayCombatFixtureBegin(run,1000,0,6,0,'hostile_crossbow'),'dual resource fixture failed')
  local foreign_original=entities[replaced_id]
  local foreign={id=replaced_id,name=foreign_original.name,class=foreign_original.class,soul={},actor={}}
  entities[replaced_id]=foreign;names[foreign.name]=foreign
  local owned_id=replaced_id==1 and 2 or 1;local owned_entity=entities[owned_id]
  before=calls;local prior_log_count=#logs
  local ended=MineCome.GameplayCombatFixtureEnd(run)
  check(calls==before+1,'replacement prevented independent owned removal or was deleted')
  check(entities[replaced_id]==foreign and names[foreign.name]==foreign,'foreign replacement removed')
  if deferred then
   check(ended and entities[owned_id]==owned_entity and #logs==prior_log_count,'deferred independent cleanup ended too early')
   pending=timers[1];timers[1]=nil;MineCome_CombatFixtureCleanupTick(pending)
   check(#logs==prior_log_count and timers[1]~=nil,'still-owned pending resource was abandoned')
   entities[owned_id]=nil;names[owned_entity.name]=nil
   pending=timers[1];timers[1]=nil;MineCome_CombatFixtureCleanupTick(pending)
  else
   check(not ended and entities[owned_id]==nil and names[owned_entity.name]==nil,'independent immediate cleanup failed')
  end
  check(calls==before+1 and next(timers)==nil,'independent cleanup repeated removal or leaked timer')
  check(logs[#logs]:match('cleanup_unconfirmed') and logs[#logs]:match('"removed":false'),'replacement concealed in terminal evidence')
  check(entities[replaced_id]==foreign and names[foreign.name]==foreign,'replacement lost after cleanup polling')
  entities={};names={};check(MineCome.GameplayCombatFixtureEnd(run),'eventual dual-resource disappearance not confirmed')
 end
end
defer_remove=false;expected_preset='10101010-c8cb-81dd-40f1-2f0554804f83';ammo_count=80
-- Default remains passive; hostile configuration must not leak across runs.
before=profiles;before_weapons=weapons
check(MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0),'passive regression after hostile mode')
check(last_params.SharedSoulGuid=='88bee0ec-f164-4282-ae1e-6576a76b9bac' and last_params.PercepDestinationrObjectAI==false and last_params.PerceptibleObjectAI==false and profiles==before and weapons==before_weapons,'hostile configuration leaked to passive mode')
check(MineCome.GameplayCombatFixtureEnd(run),'final passive cleanup failed')
check(not logs[#logs]:match('target_count'),'pair metadata leaked into a single fixture')

-- A pair has a single lifetime and independent native IDs, deliberately in
-- reverse order. Return a table for one and a native handle for the other.
local first_name='MineComeCombat_'..run..'_fixture';local second_name=first_name..'_2'
local pair_failure
XGenAIModule.SpawnEntity=function(params)
 spawns=spawns+1
 local first=params.Name==first_name
 check((first or params.Name==second_name) and not names[params.Name],'wrong or occupied pair name')
 check(params.ClassName=='NPC' and params.SharedSoulGuid=='88bee0ec-f164-4282-ae1e-6576a76b9bac' and params.PercepDestinationrObjectAI==false and params.PerceptibleObjectAI==false,'pair not passive')
 check(params.Pos.x==0 and params.Pos.y==(first and 2 or 4) and params.Pos.z==0,'wrong pair placement')
 if not first and pair_failure=='missing'then return nil end
 local e={id=first and 8 or 3,name=params.Name,class='NPC',soul={},actor={},GetName=function(self)return self.name end}
 entities[e.id]=e;names[e.name]=e
 if not first and pair_failure=='throw'then error('second native return failed')end
 return first and e or e.id
end
local pair=MineCome.GameplayCombatFixturePairBegin
local function start_pair()return pair(run,1000,0,2,0,0,4,0)end
local function poll()
 local tick=timers[1];timers[1]=nil;check(tick,'missing cleanup timer');MineCome_CombatFixtureCleanupTick(tick)
end
local function pair_receipt(event,result)
 local s=logs[#logs]
 return s:find('[MineComeCombatFixture]',1,true) and s:find('"run":"'..run..'"',1,true) and s:find('"mode":"passive"',1,true) and s:find('"event":"'..event..'","result":"'..result..'"',1,true) and s:find('"target_count":2,',1,true)
end
before=spawns
check(not pair(run,1000,0,2,0,0,6,0) and not pair(run,1000,0,6,0,0,2,0),'unsafe pair distance accepted')
check(not pair(run,1000,0,2,0,0,2,0) and not pair(run,1000,0,2,0,0,4,nil),'coincident or missing target accepted')
names[second_name]={};check(not start_pair(),'occupied second name accepted');names[second_name]=nil
check(spawns==before and next(timers)==nil,'invalid pair mutated game state')
log_count=#logs;check(start_pair(),'pair start failed')
check(#logs==log_count+1 and pair_receipt('begin','spawned') and logs[#logs]:match('"active":true'),'missing or duplicate pair begin')
check(not start_pair() and not MineCome.GameplayCombatFixtureBegin(run,1000,0,2,0) and not MineCome.GameplayCombatFixtureEnd(string.rep('b',32)),'pair lost exclusivity')
check(PathfindDebugUtils.FindDataTable(8).Pos.y==2 and PathfindDebugUtils.FindDataTable(3).Pos.y==4 and PathfindDebugUtils.FindDataTable(55).Pos.y==88,'wrong path owner')
defer_remove=true;before=calls
check(MineCome.GameplayCombatFixtureEnd(run) and MineCome.GameplayCombatFixtureEnd(run) and calls==before+2,'deferred pair removal repeated or skipped')
entities[8]=nil;names[first_name]=nil;poll()
check(#logs==log_count+1 and not start_pair() and PathfindDebugUtils.FindDataTable(3).Pos.y==4,'pair finalized after only one deletion')
entities[3]=nil;names[second_name]=nil;poll()
check(#logs==log_count+2 and pair_receipt('terminal','explicit_stop') and logs[#logs]:match('"active":false,"removed":true,"path_restored":true'),'pair cleanup receipt incomplete')
check(next(timers)==nil and PathfindDebugUtils.FindDataTable==original_find and calls==before+2,'pair timer/path leaked or removal repeated')
defer_remove=false
for _,failure in ipairs({'missing','throw'})do
 pair_failure=failure;before=calls;log_count=#logs
 check(not start_pair() and calls==before+(failure=='missing' and 1 or 2),'partial spawn cleanup failed')
 check(#logs==log_count+1 and pair_receipt('terminal','spawn_unconfirmed') and next(entities)==nil and next(names)==nil and next(timers)==nil,'partial pair leaked or reported success')
end
pair_failure=nil
for _,id in ipairs({8,3})do
 check(start_pair(),'replacement pair failed');before=calls
 local foreign={id=id,name=entities[id].name,class='NPC',soul={},actor={}}
 entities[id]=foreign;names[foreign.name]=foreign
 check(PathfindDebugUtils.FindDataTable(id).Pos.y==88,'replacement actor path hijacked')
 check(not MineCome.GameplayCombatFixtureEnd(run) and calls==before+1 and entities[id]==foreign and entities[id==8 and 3 or 8]==nil,'foreign actor removed or peer leaked')
 check(pair_receipt('terminal','cleanup_unconfirmed') and logs[#logs]:match('"removed":false,"path_restored":true'),'pair replacement concealed')
 entities[id]=nil;names[foreign.name]=nil
end
check(start_pair(),'pair expiry setup failed')
data=timers[1];timers[1]=nil;MineCome_CombatFixtureExpire(data)
check(pair_receipt('terminal','expired') and next(entities)==nil and next(names)==nil and PathfindDebugUtils.FindDataTable==original_find,'pair expiry leaked')
defer_remove=true;check(start_pair(),'pair timeout setup failed');before=calls
check(MineCome.GameplayCombatFixtureEnd(run),'pair timeout stop failed')
for i=1,40 do poll()end
check(calls==before+2 and next(timers)==nil and pair_receipt('terminal','cleanup_unconfirmed') and logs[#logs]:match('"removed":false,"path_restored":true'),'pair cleanup timeout hidden or unbounded')
entities={};names={};check(MineCome.GameplayCombatFixtureEnd(run) and calls==before+2,'late pair disappearance unconfirmed')
print('PASS owned native NPC passive/pair/unarmed/sword/bow/crossbow fixtures: official presets, isolated ranged holder/template, missing APIs, uncertain spawn, independent replacement cleanup, expiry and deferred removal (simulated engine)')
