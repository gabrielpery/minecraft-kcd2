-- SPDX-License-Identifier: GPL-3.0-or-later
-- Simulate only documented bindings and the measured twin/camera geometry.
local t,drawn,timer=11,1,nil
local function v(x,y,z)return {x=x,y=y,z=z}end
player={id=1,GetName=function()return 'Dude'end,GetWorldPos=function()return v(0,0,0)end}
local npc={id=2,GetName=function()return 'ttac_man_1'end,GetBonePos=function()return v(.2,1.5,1.18)end}
local twin={id=3,class='NPC',GetName=function()return 'DialogTwin_Dude'end,
 IsSlotValid=function(_,i)return i==0 end,IsSlotCharacter=function(_,i)return i==0 end,IsHidden=function()return false end,
 GetBonePos=function()return v(0,0,1.52)end,GetBoneDir=function()return v(1,0,0)end,GetDirectionVector=function()return v(0,1,0)end}
local writes=0
function twin:DrawSlot(i,value)
 assert(self==twin and i==0 and value~=drawn)
 drawn=value;writes=writes+1
end
local dir=v(0,-1,0)
local entities={player,npc,twin}
System={GetEntityByName=function(n)if n=='DialogTwin_Dude' then return entities[3] end end,
 GetEntity=function(i)return entities[i]end,GetViewCameraDir=function()return dir end,
 GetViewCameraPos=function()return v(.23,1.11,1.5)end,GetViewCameraFov=function()return .61 end,
 GetViewCameraUpDir=function()return v(0,0,1)end,GetCurrTime=function()return t end}
Script={SetTimerForFunction=function(ms,name,q)
 assert(ms==80 and name=='MineCome_DialoguePortraitExpiry')
 timer=q;return 1
end}
local m={}
local p={user={entity=player,id=1},target={entity=npc,id=2},movement=m,entered=false}
dofile(MINECOME_MODULE_PATH)
MineCome._gameplay_dialogue={active=p}
MineCome._gameplay_movement={active=m}
local function frame(ack)return MineCome.GameplayDialoguePortrait(p,ack)end
assert(frame(0)=='' and not p.portrait)
p.entered=true
assert(frame(0):match('^ portrait=1 0 ') and drawn==1)
assert(frame(7):match('^ portrait=1 0 ') and drawn==1)
assert(frame(1):match('^ portrait=1 1 ') and drawn==0)
local first=timer
assert(frame(1):match('^ portrait=1 1 ') and writes==1)
dir=v(0,1,0)
assert(frame(1)=='' and drawn==1 and not p.portrait)
dir=v(0,-1,0)
assert(frame(1):match('^ portrait=2 0 ') and drawn==1)
assert(frame(2):match('^ portrait=2 1 ') and drawn==0)
MineCome_DialoguePortraitExpiry(first)
assert(drawn==0)
t=t+.3;MineCome_DialoguePortraitExpiry(timer)
assert(drawn==1 and not p.portrait)
assert(frame(0)~='' and frame(3)~='' and drawn==0)
assert(frame(nil)=='' and drawn==1)
twin.this={id='an actual NPC'}
assert(frame(0)=='' and drawn==1)
twin.this=nil
assert(frame(0)~='' and frame(4)~='' and drawn==0)
entities[3]=npc
assert(frame(4)=='' and writes==7 and not p.portrait)
entities[3]=twin;drawn=1
assert(frame(0)~='' and frame(5)~='' and drawn==0)
m.stopping=true;MineCome_DialoguePortraitExpiry(timer)
assert(drawn==1 and not p.portrait)
m.stopping=nil
assert(frame(0):match('^ portrait=6 0 ') and drawn==1)
t=t+.1;assert(frame(0):match('^ portrait=6 0 '))
t=t+.21;assert(frame(0):match('^ portrait=7 0 ') and drawn==1)
assert(frame(6):match('^ portrait=7 0 ') and drawn==1)
assert(frame(7):match('^ portrait=7 1 ') and drawn==0)
MineCome._gameplay_movement=nil
MineCome_DialoguePortraitExpiry(timer)
assert(frame(7)=='' and drawn==1 and not p.portrait)
MineCome._gameplay_movement={active=m}
assert(frame(0):match('^ portrait=8 0 ') and frame(8)~='' and drawn==0)
local schedule=Script.SetTimerForFunction
Script.SetTimerForFunction=function()error('timer shutdown')end
MineCome_DialoguePortraitExpiry(timer)
assert(drawn==1 and not p.portrait)
Script.SetTimerForFunction=schedule
System.GetViewCameraFov=function()return 0/0 end
assert(frame(0)=='' and drawn==1)
print('gameplay portrait tests passed: twin identity, native cuts, stale ACK, scene expiry and cleanup')
