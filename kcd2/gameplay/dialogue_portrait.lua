-- SPDX-License-Identifier: GPL-3.0-or-later
-- KCD2Mod 1.5.5, on the verified Play game thread only. Inspected
-- Scripts.pak!Scripts/Quests/Testing/tv/light/dialog/twinteleport.xml:13
-- uses System.GetEntityByName('DialogTwin_' .. actorName). Confirmed on
-- this build that the player is Dude and his dialogue actor is a separate
-- NPC with no 'this' soul handle. Never hide the player's target or parent.
-- Tools/modding/docs/script_bind.zip: CScriptBindEntity GetName, GetBonePos,
-- GetBoneDir, GetDirectionVector, IsSlotValid/IsSlotCharacter, DrawSlot.
-- Camera, clock and timer bindings as in movement_session.lua. GetBoneDir
-- for Head follows the right axis on this skeleton (measured against the
-- twin's forward vector). Use the interlocutor for vertical gaze.
MineCome=MineCome or {}
local function finite(x)return type(x)=='number' and x==x and math.abs(x)<1000000000000 end
local function valid(v)return type(v)=='table' and finite(v.x) and finite(v.y) and finite(v.z)end
local function sub(a,b)return {x=a.x-b.x,y=a.y-b.y,z=a.z-b.z}end
local function dot(a,b)return a.x*b.x+a.y*b.y+a.z*b.z end
local function unit(v)
 if not valid(v) then return end
 local n=math.sqrt(dot(v,v))
 if n<.01 then return end
 return {x=v.x/n,y=v.y/n,z=v.z/n}
end
local function same(q)
 local e=System.GetEntity(q.id)
 return e==q.entity and e~=player and e.id==q.id and e.class=='NPC' and e.DrawSlot==q.draw
  and e:GetName()==q.name and e:IsSlotValid(0) and e:IsSlotCharacter(0)
end
local function restore(q)
 if q.hidden and same(q) and q.draw(q.entity,0,1)==false then return false end
 q.hidden=false
 return true
end
local function release(p)
 local q=p.portrait
 if q and restore(q) then p.portrait=nil end
end
local function owned(p)
 return p and p.movement and not p.movement.stopping and MineCome._gameplay_dialogue
  and p==MineCome._gameplay_dialogue.active and MineCome._gameplay_movement
  and p.movement==MineCome._gameplay_movement.active
end
-- An expired producer, interrupted dialogue or backgrounded renderer may
-- stop polling. Only restore the exact twin that accepted our hide request.
function MineCome_DialoguePortraitExpiry(q)
 if type(q)~='table' or not q.hidden or not q.owner or q.owner.portrait~=q then return end
 local ok,t=pcall(System.GetCurrTime)
 if ok and finite(t) and finite(q.last) and t>=q.last and t-q.last<.23 and owned(q.owner) then
  local scheduled,id=pcall(Script.SetTimerForFunction,80,'MineCome_DialoguePortraitExpiry',q,true)
  if scheduled and id then return end
 end
 pcall(release,q.owner)
end
local function candidate(p)
 local user=p.user.entity
 if user~=player or user.id~=p.user.id or user:GetName()~='Dude' then return end
 local name='DialogTwin_'..user:GetName()
 local e=System.GetEntityByName(name)
 if not e or not e.id or e==p.target.entity or e==user or e.class~='NPC' or e.this~=nil or
    type(e.DrawSlot)~='function' or e:IsHidden()~=false then return end
 local head,at=e:GetBonePos('Head'),user:GetWorldPos()
 local c=System.GetViewCameraPos()
 local f,u=unit(System.GetViewCameraDir()),unit(System.GetViewCameraUpDir())
 local lens=System.GetViewCameraFov()
 local body=unit(e:GetDirectionVector())
 if not valid(head) or not valid(at) or not valid(c) or not f or not u or math.abs(dot(f,u))>.02
    or not finite(lens) or lens<.12 or lens>2.3 or not body then return end
 local offset=sub(head,at)
 if dot(offset,offset)>9 then return end
 local rel=sub(head,c)
 local depth=dot(rel,f)
 -- Only front-facing shots of the player. Leave the reverse shot, profile
 -- cutaways, distant views and over-the-shoulder foreground to the director.
 if depth<.45 or depth>12 or dot(rel,body)>-.12*depth then return end
 local scale=depth*math.tan(lens*.5)
 local v=dot(rel,u)
 if math.abs(v)>.62*scale or dot(rel,rel)-depth^2-v^2>(1.38*scale)^2 then return end
 local gaze=body
 local right=unit(e:GetBoneDir('Head'))
 if right then
  local level=unit({x=-right.y,y=right.x,z=0})
  if level and dot(body,level)>.5 then gaze=level end
 end
 local other=p.target.entity
 if other and System.GetEntity(p.target.id)==other then
  local actor=System.GetEntityByName('DialogTwin_'..other:GetName()) or other
  local eyes=actor:GetBonePos('Head')
  local to=valid(eyes) and unit(sub(eyes,head))
  if to and dot(to,body)>.25 then
   gaze=unit({x=gaze.x,y=gaze.y,z=math.max(-.55,math.min(.55,to.z))})
  end
 end
 return e,name,string.format('%.5f %.5f %.5f %.6f %.6f %.6f %.6f %.6f %.6f %.6f %.6f %.6f %.6f %.6f %.6f %.6f',
  rel.x,rel.y,rel.z,f.x,f.y,f.z,u.x,u.y,u.z,lens,body.x,body.y,body.z,gaze.x,gaze.y,gaze.z)
end
local function update(p,ack)
 local state=MineCome._gameplay_dialogue
 local e,name,data=candidate(p)
 local q=p.portrait
 local t=System.GetCurrTime()
 if not finite(t) then release(p);return '' end
 -- If a pose expires in transit before its first displayed frame, the
 -- worker retires its number. Retry with a fresh one, never hide on the
 -- strength of a delayed receipt for the withdrawn shot.
 if q and (e~=q.entity or not same(q) or t<q.created or
           not q.hidden and ack~=q.shot and t-q.created>=.30) then
  release(p);q=p.portrait
  if q then return '' end
 end
 if not e or q and e~=q.entity then return '' end
 if not q then
  local seq=(state.next_shot or 0)+1
  if seq>10000000 then return '' end
  q={owner=p,entity=e,name=name,id=e.id,draw=e.DrawSlot,shot=seq,created=t}
  if not same(q) then return '' end
  state.next_shot=seq;p.portrait=q
 elseif ack==q.shot then
  q.last=t
  if not q.hidden then
   if not Script.SetTimerForFunction(80,'MineCome_DialoguePortraitExpiry',q,true) then return '' end
   q.hidden=true
   if q.draw(e,0,0)==false then release(p);return '' end
  end
 elseif q.hidden then release(p);return '' end
 return string.format(' portrait=%d %d %s',q.shot,q.hidden and 1 or 0,data)
end
function MineCome.GameplayDialoguePortrait(p,ack)
 if not p then return '' end
 if p.entered and owned(p) and finite(ack) and ack>=0 and ack==math.floor(ack) then
  local ok,info=pcall(update,p,ack)
  if ok then return info end
 end
 pcall(release,p)
 return ''
end
