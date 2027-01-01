-- SPDX-License-Identifier: GPL-3.0-or-later
-- Loaded by the exact-build gameplay host, called only on the game thread.
-- KCD2Mod/Data/Scripts.pak, Scripts/Entities/AI/Shared/BasicAIActions.lua:
-- 25-44,71-74,109-146 are the native talk button and its enabled checks.
-- OnTalk:197-199 calls RequestDialog with the player's entity handle.
-- NPC.lua:178 and NPC_Female.lua:190 include this mixin. This is not quick
-- chat. Leave all branch choices and ending the conversation to the player.
-- Tools/modding/docs/script_bind/script_bind.zip (2025_01_14) Actor.RequestDialog
-- is asynchronous. Human.IsInDialog also includes monologues. Correlate both
-- parties after a clear baseline using DialogModule.IsSoulInDialog(soulWuid).
MineCome=MineCome or {}
MineCome._gameplay_dialogue=MineCome._gameplay_dialogue or {}
local state=MineCome._gameplay_dialogue
local MAX_DISTANCE,ENTRY_TIMEOUT,EXIT_QUIET=4.5,8,.25
local function finite(v)return type(v)=='number' and v==v and v>-math.huge and v<math.huge end
local function integer(v,a,b)return finite(v) and v>=a and v<=b and math.floor(v)==v end
local function valid_run(v)return type(v)=='string' and #v==32 and v:match('^[a-f0-9]+$')~=nil end
local function valid_token(v)return integer(v,1,10000000)end
local function vector(v)
 return type(v)=='table' and finite(v.x) and finite(v.y) and finite(v.z)
  and math.abs(v.x)<10000000 and math.abs(v.y)<10000000 and math.abs(v.z)<10000000
end
local function distance(a,b)return math.sqrt((a.x-b.x)^2+(a.y-b.y)^2+(a.z-b.z)^2)end
local function clock()
 local t=System.GetCurrTime()
 if finite(t) and t>=0 then return t end
end
local function wuid(e)
 local id=e.this and e.this.id
 if id~=__null and (type(id)=='userdata' or type(id)=='string' and id~='' or finite(id) and id>0)then return id end
end
local function identity(e)
 if type(e)~='table' or not e.actor or not e.human or not e.soul or not wuid(e)
  or not (type(e.id)=='userdata' or integer(e.id,1,9007199254740991)) or System.GetEntity(e.id)~=e then return nil end
 return {entity=e,id=e.id,wuid=wuid(e),actor=e.actor,human=e.human,soul=e.soul}
end
local function current(a)
 local e=System.GetEntity(a.id)
 return e==a.entity and e.id==a.id and wuid(e)==a.wuid and e.soul==a.soul and e.actor==a.actor and e.human==a.human
end
local function movement(run)
 local m=MineCome._gameplay_movement and MineCome._gameplay_movement.active
 if m and m.run==run and not m.stopping and player and m.entity==player and m.id==player.id then return m end
end
local function owner(p)
 return state.active==p and movement(p.run)==p.movement and player==p.user.entity and current(p.user)
end
local function in_dialog(a)
 local answer=a.human:IsInDialog()
 if type(answer)~='boolean' then return nil end
 if DialogModule and type(DialogModule.IsSoulInDialog)=='function' then
  local soul=DialogModule.IsSoulInDialog(a.wuid)
  if type(soul)~='boolean' then return nil end
  return answer or soul
 end
 return answer
end
local function target_in_dialog(a)
 if current(a) then return in_dialog(a) end
 -- The stock action requests dialog twins. Once the request was sent,
 -- never dereference a replaced entity or accept a recycled handle as proof.
 -- The original soul can still answer for the selected participant.
 if DialogModule and type(DialogModule.IsSoulInDialog)=='function' then
  local answer=DialogModule.IsSoulInDialog(a.wuid)
  if type(answer)=='boolean' then return answer end
 end
end
local function eligible(p)
 local npc=p.target.entity
 if movement(p.run)~=p.movement or player~=p.user.entity or not current(p.user) or not current(p.target) then return 'identity_changed' end
 if in_dialog(p.user)~=false or in_dialog(p.target)~=false then return 'dialogue_busy' end
 if p.user.human:IsPickpocketing()~=false or npc.actor:IsDead()~=false or npc.actor:IsUnconscious()~=false then return 'unsafe_actor' end
 if p.user.actor:CanInteractWith(npc.id)~=true then return 'out_of_reach' end
 if npc:TestActorCanTalk()~=true then return 'talk_unavailable' end
end

-- PressurizedObject.lua:308-312 and CScriptBindPhysics__RayWorldIntersection:
-- displacement is the full segment. Skip only the player. Never search past
-- a wall, animal or an NPC with the Talk action disabled. The optional guest
-- block distance caps the reach even if the native scene itself is clear.
local function aimed(p,origin,dir)
 if not vector(origin) or not vector(dir) then return nil,'invalid_view' end
 local length=math.sqrt(dir.x^2+dir.y^2+dir.z^2)
 if math.abs(length-1)>.025 then return nil,'invalid_view' end
 local reach=MineCome.GameplayMovementDialogueReach(p.run,origin,dir,p.range)
 if not finite(reach) or reach<.05 or reach>p.range then return nil,'blocked' end
 local feet=player:GetWorldPos()
 if not vector(feet) or distance(feet,origin)>3 or not integer(ent_all,1,2147483647) then return nil,'invalid_view' end
 local function offset(n)return {x=dir.x*n/length,y=dir.y*n/length,z=dir.z*n/length} end
 local hits={}
 local count=Physics.RayWorldIntersection({x=origin.x,y=origin.y,z=origin.z},offset(reach),16,ent_all,p.user.id,nil,hits)
 if not integer(count,0,15) or hits[count+1]~=nil then return nil,'ray_invalid' end
 local first
 for i=1,count do
  local h=hits[i]
  if type(h)~='table' or not finite(h.dist) or h.dist<0 or h.dist>reach or not vector(h.pos) then return nil,'ray_invalid' end
  local v=offset(h.dist)
  if distance(h.pos,{x=origin.x+v.x,y=origin.y+v.y,z=origin.z+v.z})>.03 then return nil,'ray_invalid' end
  if not first or h.dist<first.dist then first=h end
 end
 if not first then return nil,'no_target' end
 if first.dist<.01 or first.dist>=reach then return nil,'blocked' end
 local e=first.entity
 if type(e)~='table' or e==player or (e.class~='NPC' and e.class~='NPC_Female') then return nil,'blocked' end
 for i=1,count do
  if hits[i].entity~=e and hits[i].dist<=first.dist+.001 then return nil,'blocked' end
 end
 return e
end
local function select_target(p)
 local v=MineCome.GameplayMovementCombatView(p.run)
 if not v or v.entity~=player or v.id~=p.user.id then return 'view_unavailable' end
 local e,why=aimed(p,v.origin,v.direction)
 if not e then return why end
 p.target=identity(e)
 if not p.target or p.target.wuid==p.user.wuid then return 'identity_unavailable' end
 return eligible(p)
end
-- Sampled alongside the existing actor list. This never reserves a request,
-- moves the camera, fires a dialog, or transfers an entity handle to Java.
function MineCome.GameplayDialogueHint(run)
 local h=MineCome._gameplay_hud and MineCome._gameplay_hud.active
 local m=movement(run)
 if not m or not h or h.movement~=m or h.run~=run or not h.applied or not h.hide_hints or
    h.end_requested or (state.active and state.active.movement==m) or
    not MineCome.GameplayMovementDialogueReady(run) then return end
 local p={run=run,movement=m,user=identity(player),range=MAX_DISTANCE}
 if not p.user or select_target(p) then return end
 local a=p.target
 local ok,key=pcall(function()return a.soul:GetNameStringId()end)
 if not ok or type(key)~='string' or #key>128 or not key:match('^[a-zA-Z0-9_%-]+$') then key='' end
 if current(a) and current(p.user) and movement(run)==m then return a.entity,key end
end
local function finish(p,result,reason)
 if state.active==p then state.active=nil end
 return result,reason
end
local function restore(p,t,result,reason)
 if not p.restore_at then
  p.restore_at=t;p.result=result;p.reason=reason
 end
 if not owner(p) then return 'failed','owner_changed' end
 local ok,why=MineCome.GameplayMovementDialogueRelease(p.run,p.token)
 if ok==true then return finish(p,p.result,p.reason) end
 if why=='dialogue_settling' and t-p.restore_at<2 then return 'restoring',why end
 return 'failed',why or 'release_failed'
end
-- KCD2Mod 1.5.5 DumpCommandsVars, ConsoleHTMLHelp/CRYAUTOGEN/
-- WHOPENINVENTORY. The built-in command opens the named actor's inventory,
-- which includes the Journal tab. Only the player's verified stock name is
-- eligible. No text, target or command can be supplied by the guest.
local function inventory_ready(p)
 if type(System.GetFrameTime)~='function' or type(System.ExecuteCommand)~='function' or
    type(System.GetEntityByName)~='function' or type(MineCome.GameplayOutfitBeforeInventory)~='function' or
    type(player.GetName)~='function' or player:GetName()~='Dude' or System.GetEntityByName('Dude')~=player or
    in_dialog(p.user)~=false or p.user.human:IsPickpocketing()~=false or
    p.user.actor:IsDead()~=false or p.user.actor:IsUnconscious()~=false then return false end
 local dt=System.GetFrameTime()
 return finite(dt) and dt>=.00025 and current(p.user) and movement(p.run)==p.movement
end
local function hold(p,t)
 if not owner(p) then return 'failed','owner_changed' end
 p.hold_attempted=true
 local ok,why=MineCome.GameplayMovementDialogueHold(p.run,p.token)
 if ok~=true then
  if why=='dialogue_settling' then
   if t-p.start<.5 then return 'pending',why end
   return restore(p,t,'denied','camera_timeout')
  end
  if not owner(p) then return 'failed','owner_changed' end
  return finish(p,'denied',why or 'unsafe_player')
 end
 if p.menu then
  if not inventory_ready(p) or not MineCome.GameplayOutfitBeforeInventory(p.run,p.movement,p.token) or
     not owner(p) or not inventory_ready(p) then return restore(p,t,'denied','inventory_unavailable') end
  p.requested=t
  System.ExecuteCommand('wh_openInventory Dude')
  return 'pending','requested'
 end
 -- Hold may relinquish a calibrated eye or a pitch override. Confirm the
 -- same person through KCD's actual eye before making a single request.
 -- Camera getters follow movement_session.lua snapshot().
 local e,miss=aimed(p,System.GetViewCameraPos(),System.GetViewCameraDir())
 if e~=p.target.entity then return restore(p,t,'denied',miss or 'target_changed') end
 local denied=eligible(p)
 if denied or not owner(p) or not current(p.target) then return restore(p,t,'denied',denied or 'target_changed') end
 p.requested=t
 local accepted=p.target.actor:RequestDialog(p.user.id,'',false,true)
 if accepted==false then return restore(p,t,'denied','request_refused') end
 return 'pending','requested'
end
local function request(run,token,limit,menu)
 local m=movement(run)
 if not m then return 'denied','movement_unavailable' end
 if state.movement~=m then
  state.movement=m;state.active=nil;state.last=0
 end
 if state.active then return 'denied','dialogue_busy' end
 if token<=state.last then return 'denied','stale_token' end
 state.last=token
 if limit~=nil and (not finite(limit) or limit<0) then return 'denied','invalid_distance' end
 if limit and limit<.05 then return 'denied','blocked' end
 local t=clock()
 if not t then return 'failed','clock_unavailable' end
 local p={run=run,token=token,movement=m,menu=menu,start=t,last=t,user=identity(player),range=math.min(limit or MAX_DISTANCE,MAX_DISTANCE)}
 if not p.user then return 'denied','player_unavailable' end
 if type(MineCome.GameplayMovementDialogueHold)~='function' or type(MineCome.GameplayMovementDialogueRelease)~='function' then
  return 'failed','movement_api_missing'
 end
 if menu then
  if not inventory_ready(p) then return 'denied','inventory_unavailable' end
 else
  local denied=select_target(p)
  if denied then return 'denied',denied end
  if not current(p.target) or not current(p.user) or movement(run)~=m then return 'denied','identity_changed' end
 end
 state.active=p
 return hold(p,t)
end
local function inventory(run,token)return request(run,token,nil,true)end
local function poll(run,token,displayed,loading)
 local p=state.active
 if not p or p.run~=run or p.token~=token then return 'denied','stale_token' end
 if not owner(p) then return 'failed','owner_changed' end
 local t=clock()
 if not t or t<p.last then return 'failed','clock_unavailable' end
 p.last=t
 -- Selecting Trade/Repair can end the dialogue and move into the native
 -- inventory. KCD2Mod 1.5.5 advances simulation at ~0.001x there, even
 -- while Calendar.IsWorldTimePaused() reports false. Do not start counting
 -- a quiet exit or reattach controls behind a menu, however long it stays up.
 if p.menu and p.requested and type(System.GetFrameTime)~='function' then return 'failed','frame_time_unavailable' end
 if (p.entered or p.menu and p.requested) and type(System.GetFrameTime)=='function' then
  local dt=System.GetFrameTime()
  if not finite(dt) or dt<0 then return 'failed','frame_time_unavailable' end
  if dt<.00025 then
   p.entered=true
   p.quiet=nil;p.restore_at=nil
   return 'active','native_menu'
  end
 end
 if p.restore_at then
  if not p.requested or in_dialog(p.user)==false then return restore(p,t) end
  -- A line transition may resume while the first-person camera is settling.
  p.restore_at=nil;p.quiet=nil
 end
 if not p.requested then return hold(p,t) end
 local user=in_dialog(p.user)
 if user==nil then return 'failed','dialogue_unreadable' end
 if p.menu and not p.entered then
  -- On a cold load the character fader can wait for streaming for
  -- 50 seconds before simulation slows down. Never resume gameplay
  -- behind an observed load, or resend the open command.
  if loading==true and displayed==nil then p.loading=true end
  if p.loading then
   if t-p.requested>=75 then return 'failed','menu_load_timeout' end
   return 'pending','loading_menu'
  end
  if t-p.requested<3 then return 'pending','awaiting_menu' end
  if user then return 'failed','entry_unconfirmed' end
  return restore(p,t,'denied','menu_timeout')
 end
 if not p.entered then
  local target=target_in_dialog(p.target)
  if target==nil then return 'failed','dialogue_unreadable' end
  if user and target then p.entered=true
  elseif t-p.requested<ENTRY_TIMEOUT then return 'pending','awaiting_entry'
  elseif user then return 'failed','entry_unconfirmed'
  else return restore(p,t,'denied','entry_timeout') end
 end
 if user then p.quiet=nil;return 'active',p.menu and 'native_menu' or 'in_dialogue' end
 p.quiet=p.quiet or t
 if t-p.quiet<EXIT_QUIET then return 'restoring','awaiting_exit' end
 return restore(p,t,'closed','movement_restored')
end
local function ending(run)
 local p=state.active
 if not p then return 'closed','idle' end
 if p.run~=run then return 'denied','wrong_run' end
 if not owner(p) then return finish(p,'failed','owner_changed') end
 if not p.hold_attempted then return finish(p,'closed','idle') end
 -- End is session teardown. Never interrupt the native conversation or
 -- take the camera back from a pending request. MovementEnd owns teardown.
 if p.requested and (p.menu or not p.entered and not p.restore_at or in_dialog(p.user)~=false) then
  return 'failed','movement_end_required'
 end
 return restore(p,clock(),'closed','ended')
end
local function command(fn,run,token,limit,loading)
 local ok,result,reason
 local previous=state.active
 if valid_run(run) and (fn==ending or valid_token(token)) then
  ok,result,reason=pcall(fn,run,token,limit,loading)
  if not ok then result,reason='failed','native_api_error' end
 else result,reason='denied','invalid_command' end
 if type(reason)~='string' or not reason:match('^[%w_]+$') then reason='unknown' end
 System.LogAlways(string.format('[MineComeGameplayDialogue] run=%s token=%d state=%s reason=%s%s',
  valid_run(run) and run or string.rep('0',32),valid_token(token) and token or 0,result,reason,
  valid_run(run) and previous and not previous.menu and previous.run==run and previous.token==token and MineCome.GameplayDialoguePortrait and
  MineCome.GameplayDialoguePortrait(previous,fn==poll and result=='active' and reason=='in_dialogue' and limit or nil) or ''))
 return result,reason
end
function MineCome.GameplayDialogueRequest(run,token,max_distance)return command(request,run,token,max_distance)end
function MineCome.GameplayDialogueInventory(run,token)return command(inventory,run,token)end
function MineCome.GameplayDialoguePoll(run,token,displayed,loading)return command(poll,run,token,displayed,loading)end
function MineCome.GameplayDialogueEnd(run)
 local last=state.movement and state.movement.run==run and state.last or 0
 return command(ending,run,last)
end
