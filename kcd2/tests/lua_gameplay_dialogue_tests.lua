-- SPDX-License-Identifier: GPL-3.0-or-later
-- Only simulated actors, movement ownership, physics and dialog bindings.
local run,other=string.rep('a',32),string.rep('b',32)
local now,npc,entities,logs,hits,rays,held,holds,releases,requests,view
local hold_result,release_result,request_result,can_interact,on_ray
local function point(y)return {x=0,y=y,z=1.62} end
local function actor(id)
 local e={class='NPC',id=id,this={id='wuid'..id},actor={},soul={},human={},talk=true,dialog=false}
 function e:GetWorldPos()return {x=0,y=0,z=0} end
 function e.human:IsInDialog()return e.dialog end
 function e.human:IsPickpocketing()return false end
 function e.actor:IsDead()return false end
 function e.actor:IsUnconscious()return false end
 function e.actor:CanInteractWith(target)
  assert(e==player and target==npc.id,'range check on wrong actor')
  return can_interact
 end
 function e:TestActorCanTalk()return self.talk end
 function e.actor:RequestDialog(who,roles,once,twins,...)
  assert(held and e==npc and e==entities[e.id] and who==player.id and who~=player.this.id)
  assert(roles=='' and once==false and twins==true and select('#',...)==0)
  requests=requests+1
  return request_result
 end
 return e
end
local function hit(e,d)return {entity=e,dist=d,pos=point(d)} end
local function setup()
 now=10;logs={};rays=0;held=nil;holds=0;releases=0;requests=0
 hold_result=nil;release_result=nil;request_result=true;can_interact=true;on_ray=nil
 player=actor(1);npc=actor(2);entities={player,npc,actor(3)};hits={hit(npc,1.5)}
 view={entity=player,id=player.id,origin=point(0),direction={x=0,y=1,z=0}}
 MineCome._gameplay_movement={active={run=run,entity=player,id=player.id}}
 DialogModule={IsSoulInDialog=function(wuid)
  for _,e in pairs(entities)do if wuid==e.this.id then return e.speaking==true end end
  error('dialogue requires WUID')
 end}
end
System={
 GetEntity=function(id)return entities[id]end,GetCurrTime=function()return now end,
 GetViewCameraPos=function()assert(held);return point(0)end,
 GetViewCameraDir=function()assert(held);return {x=0,y=1,z=0}end,
 LogAlways=function(message)logs[#logs+1]=message end
}
ent_all=287
Physics={RayWorldIntersection=function(origin,dir,count,mask,skip1,skip2,out)
 assert(skip1==player.id and skip2==nil and count==16 and mask==ent_all)
 assert(origin.y==0 and origin.z==1.62 and dir.x==0 and dir.z==0 and dir.y>0 and dir.y<=4.5)
 rays=rays+1
 if on_ray then on_ray() end
 for i,h in ipairs(hits)do out[i]=h end
 return #hits
end}
MineCome={
 GameplayMovementCombatView=function(id)assert(id==run and not held);return view end,
 GameplayMovementDialogueReach=function(id,o,d,max)assert(id==run);return max end,
 GameplayMovementDialogueHold=function(id,token)
  assert(id==run and (not held or held==token))
  holds=holds+1
  if not hold_result or hold_result=='dialogue_settling' then held=token end
  return not hold_result,hold_result
 end,
 GameplayMovementDialogueRelease=function(id,token)
  assert(id==run and held==token and not player.dialog and not player.speaking)
  releases=releases+1
  if release_result then return false,release_result end
  held=nil;return true
 end
}
dofile(MINECOME_MODULE_PATH)
local request,poll,ending=MineCome.GameplayDialogueRequest,MineCome.GameplayDialoguePoll,MineCome.GameplayDialogueEnd
local function expect(expected,fn,id,token,limit)
 local n=#logs
 local state,why=fn(id,token,limit)
 assert(#logs==n+1,'expected one receipt per command')
 local received,serial,phase,reason=logs[n+1]:match('^%[MineComeGameplayDialogue%] run=([a-f0-9]+) token=(%d+) state=([a-z]+) reason=([%w_]+)$')
 assert(received and #received==32 and phase==state and reason==why,logs[n+1])
 if id==run or id==other then assert(received==id) end
 if type(token)=='number' and token>=1 and token<=10000000 and token%1==0 then assert(tonumber(serial)==token)end
 assert(state==expected,'expected '..expected..', got '..logs[n+1])
 return why
end

do
 setup()
 local m=MineCome._gameplay_movement.active
 local h={run=run,movement=m,hide_hints=true,applied=true}
 MineCome._gameplay_hud={active=h}
 MineCome.GameplayMovementDialogueReady=function(id)return id==run end
 local hint=MineCome.GameplayDialogueHint
 npc.soul.GetNameStringId=function()return 'actor_Id-1' end
 local e,key=hint(run);assert(e==npc and key=='actor_Id-1' and rays==1)
 npc.soul.GetNameStringId=function()return 'bad"key' end
 e,key=hint(run);assert(e==npc and key=='')
 npc.soul.GetNameStringId=nil;e,key=hint(run);assert(e==npc and key=='')
 h.hide_hints=false;assert(not hint(run));h.hide_hints=true
 npc.dialog=true;assert(not hint(run));npc.dialog=false
 npc.talk=false;assert(not hint(run));npc.talk=true
 hits={hit(npc,1.5),hit(nil,.5)};assert(not hint(run))
 hits={hit(npc,1.5)};on_ray=function()entities[2]=actor(2)end;assert(not hint(run))
 assert(not hint(other) and holds==0 and requests==0 and releases==0 and #logs==0)
 MineCome._gameplay_hud=nil
end

-- A guest wall blocks the native actor, even when it appears between
-- the calibrated eye ray and KCD's camera handoff.
do
 local old=MineCome.GameplayMovementDialogueReach
 setup()
 MineCome.GameplayMovementDialogueReach=function()return 0 end
 expect('denied',request,run,1)
 assert(rays==0 and requests==0 and holds==0)
 setup()
 MineCome.GameplayMovementDialogueReach=function(id,o,d,max)return held and 0 or max end
 expect('denied',request,run,1)
 assert(requests==0 and rays==1 and not held)
 MineCome.GameplayMovementDialogueReach=old
end

-- Synchronous acceptance is not native entry. Commands for the wrong run
-- or token must never release someone else's hold or send a second request.
setup()
expect('pending',request,run,1,12)
assert(rays==2 and requests==1 and held==1)
expect('denied',request,run,1)
expect('denied',request,run,2)
expect('denied',poll,run,2)
expect('denied',ending,other)
expect('pending',poll,run,1)
player.dialog=true
expect('pending',poll,run,1)
npc.speaking=true
expect('active',poll,run,1)
now=now+30;expect('active',poll,run,1)
assert(releases==0 and requests==1)
player.dialog=false;player.speaking=true
expect('active',poll,run,1)
player.speaking=false;npc.speaking=false
-- The player can be out of dialogue while a native shop is open.
-- Even a long visit must be followed by a full, running-world quiet period.
System.GetFrameTime=function()return .00001 end
assert(expect('active',poll,run,1)=='native_menu')
now=now+1;assert(expect('active',poll,run,1)=='native_menu')
assert(releases==0 and held)
System.GetFrameTime=function()return .012 end
expect('restoring',poll,run,1)
now=now+.10;player.dialog=true
expect('active',poll,run,1)
assert(releases==0)
player.dialog=false;expect('restoring',poll,run,1)
now=now+.30;release_result='dialogue_settling';expect('restoring',poll,run,1)
assert(releases==1 and held)
player.dialog=true;expect('active',poll,run,1)
player.dialog=false;expect('restoring',poll,run,1)
now=now+.30;release_result=nil;expect('closed',poll,run,1)
assert(not held and releases==2 and requests==1)
expect('denied',request,run,1)
expect('closed',ending,run)
expect('denied',request,run,1)
expect('pending',request,run,2)
expect('failed',ending,run)
assert(held==2 and releases==2,'pending interaction must defer cleanup to movement teardown')

-- I uses the same detached input and stable pose as R, with no NPC,
-- no ray, no substitutions and no second request while KCD owns a menu.
do
 local menu=MineCome.GameplayDialogueInventory
 local count,prepared,dt=0,0,.01
 local function fresh()
  setup()
  function player:GetName()return 'Dude'end
  dt=.01
 end
 System.GetEntityByName=function(key)assert(key=='Dude');return player end
 System.GetFrameTime=function()return dt end
 System.ExecuteCommand=function(value)
  assert(value=='wh_openInventory Dude' and held and prepared>count)
  count=count+1
 end
 MineCome.GameplayOutfitBeforeInventory=function(id,m,token)
  assert(id==run and m==MineCome._gameplay_movement.active and held==token)
  prepared=prepared+1;return true
 end
 fresh();dt=.00001;assert(expect('denied',menu,run,1)=='inventory_unavailable' and holds==0)
 fresh();player.GetName=function()return 'NotDude'end;expect('denied',menu,run,1)
 fresh();player.speaking=true;expect('denied',menu,run,1)
 fresh();hold_result='dialogue_settling';expect('pending',menu,run,1)
 assert(count==0 and prepared==0 and rays==0)
 hold_result=nil;expect('pending',poll,run,1)
 assert(count==1 and requests==0 and rays==0)
 expect('denied',request,run,2);expect('denied',menu,run,2)
 assert(expect('pending',poll,run,1)=='awaiting_menu')
 dt=.0000102;assert(expect('active',poll,run,1)=='native_menu')
 now=now+80;expect('active',poll,run,1)
 dt=.01;expect('restoring',poll,run,1)
 now=now+.21;dt=.00001;expect('active',poll,run,1)
 now=now+1;dt=.01;expect('restoring',poll,run,1)
 now=now+.1;expect('restoring',poll,run,1)
 now=now+.2;expect('closed',poll,run,1)
 assert(count==1 and prepared==1 and releases==1 and not held)
 expect('denied',menu,run,1)
 expect('pending',request,run,2);assert(requests==1)
 fresh();expect('pending',menu,run,1);now=now+3.1
 assert(expect('denied',poll,run,1)=='menu_timeout' and not held and count==2)
 fresh();expect('pending',menu,run,1);dt=.00001;expect('active',poll,run,1)
 assert(expect('failed',ending,run)=='movement_end_required' and held)
 fresh();expect('pending',menu,run,1);dt=0/0;expect('failed',poll,run,1)
 fresh();MineCome.GameplayOutfitBeforeInventory=function()return false end
 assert(expect('denied',menu,run,1)=='inventory_unavailable' and not held and count==4)
 fresh()
 MineCome.GameplayOutfitBeforeInventory=function()prepared=prepared+1;return true end
 expect('pending',menu,run,1)
 now=now+.5;local phase,why=poll(run,1,nil,true)
 assert(phase=='pending' and why=='loading_menu' and requests==0)
 now=now+50;assert(expect('pending',poll,run,1)=='loading_menu' and count==5 and held)
 dt=.0000102;expect('active',poll,run,1);dt=.01;expect('restoring',poll,run,1)
 now=now+.26;expect('closed',poll,run,1);assert(not held and count==5)
 fresh();expect('pending',menu,run,1);poll(run,1,nil,true)
 now=now+76
 assert(expect('failed',poll,run,1)=='menu_load_timeout' and held and count==6)
 System.ExecuteCommand=nil;System.GetEntityByName=nil;MineCome.GameplayOutfitBeforeInventory=nil
end

-- Both camera rays must see the same current NPC. Never click through an
-- ineligible target or silently swap to a replacement sharing their handle.
for _,modify in ipairs({
 function()hits={}end,
 function()hits={hit(npc,1.5),hit(nil,1.3)}end,
 function()hits={hit(npc,1.5),hit(nil,1.5)}end,
 function()hits={hit(entities[3],1.2),hit(npc,1.5)};entities[3].class='Horse'end,
 function()hits[1].pos.z=0 end,
 function()hits[1].dist=0/0 end,
 function()npc.class='Dog'end,
 function()npc.talk=false;hits[2]=hit(entities[3],2) end,
 function()npc.speaking=true end,
 function()npc.actor.IsUnconscious=function()return true end end,
 function()npc.actor.IsDead=function()return true end end,
 function()player.human.IsPickpocketing=function()return true end end,
 function()player.dialog=true end,
 function()can_interact=false end,
 function()view.direction.z=.9 end,
 function()view.origin.x=8 end,
 function()view.id=2 end,
 function()npc.this.id=nil end,
 function()npc.this.id=player.this.id end,
 function()entities[2]=actor(2)end,
 function()hold_result='unsafe_player_state'end
})do
 setup();modify();expect('denied',request,run,1)
 assert(not held and requests==0 and releases==0)
end
for _,modify in ipairs({
 function()hits={hit(entities[3],1.4)}end,
 function()hits={hit(nil,1.4)}end,
 function()npc.this.id='different'end,
 function()entities[2]=actor(2)end,
 function()npc.talk=false end,
 function()can_interact=false end
})do
 setup();on_ray=function()if rays==2 then modify()end end
 expect('denied',request,run,1)
 assert(not held and requests==0 and releases==1)
end

setup()
expect('denied',request,run..'\n',1)
for _,invalid in ipairs({0,-1,.1,'x',10000001,math.huge})do expect('denied',request,run,invalid)end
expect('denied',request,run,1,-1)
expect('denied',request,run,2,0/0)
expect('denied',request,run,3,0)
assert(rays==0)
expect('denied',request,run,4,1.4)
expect('denied',request,run,5,1.5)
assert(not held and requests==0)
setup();hold_result='dialogue_settling';npc.class='NPC_Female'
expect('pending',request,run,1)
assert(requests==0 and holds==1 and rays==1)
now=now+.1;hold_result=nil;expect('pending',poll,run,1)
assert(requests==1 and holds==2 and rays==2)
now=now+8.1;expect('denied',poll,run,1)
assert(not held and releases==1)
setup();hold_result='dialogue_settling';expect('pending',request,run,1)
now=now+.6;expect('denied',poll,run,1)
assert(not held and requests==0)
setup();request_result=false;expect('denied',request,run,1)
assert(not held and releases==1 and requests==1)
setup();expect('pending',request,run,1);player.dialog=true;npc.dialog=true
expect('active',poll,run,1);assert(expect('failed',ending,run)=='movement_end_required')
assert(expect('failed',ending,run)=='movement_end_required')
assert(held and releases==0)
-- Dialogue twins may replace the physical NPC. The original WUID, rather
-- than a new speaker with the same entity handle, must be in dialogue.
setup();expect('pending',request,run,1)
local selected=npc.this.id
entities[2]=actor(2);entities[2].this.id='different';entities[2].speaking=true
npc.human.IsInDialog=function()error('stale NPC access')end
player.dialog=true
local original_speaking=false
DialogModule.IsSoulInDialog=function(id)
 if id==selected then return original_speaking end
 assert(id==player.this.id,'substituted soul')
 return true
end
expect('pending',poll,run,1)
original_speaking=true;expect('active',poll,run,1)
setup();expect('pending',request,run,1);player.this.id='changed';expect('failed',poll,run,1)
assert(releases==0)
setup();expect('pending',request,run,1);now=now-1;assert(expect('failed',poll,run,1)=='clock_unavailable')
setup();expect('pending',request,run,1);player.dialog=nil;assert(expect('failed',poll,run,1)=='dialogue_unreadable')
setup();npc.actor.RequestDialog=function()requests=requests+1;error('uncertain outcome') end
assert(expect('failed',request,run,1)=='native_api_error')
expect('denied',request,run,1)
assert(expect('failed',ending,run)=='movement_end_required' and requests==1 and releases==0)
setup();expect('pending',request,run,1);now=now+9;release_result='dialogue_settling'
expect('restoring',poll,run,1);now=now+2.1;assert(expect('failed',poll,run,1)=='dialogue_settling')
assert(held and requests==1)
