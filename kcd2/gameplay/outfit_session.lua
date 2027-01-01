-- SPDX-License-Identifier: GPL-3.0-or-later
-- Play only. The validated combat owner supplies the same player, process,
-- clock and stop/expiry paths. No new timer or polling channel.
-- 1.5.5 Scripts.pak: Scripts/Entities/actor/player.lua:745-752 (item WUID),
-- Scripts/Debug/CombatDebug.lua:204-213 (remove only our own buff instance),
-- AI/crime/checkPlayerConspicuousness.xml:47-76 (upper and lower coverage).
-- 2025_01_14 script_bind: Inventory.FindItem/GetCountOfClass/CreateItem/
-- HasItem/DeleteItem, ItemManager.GetItem, Actor.EquipInventoryItem/
-- UnequipInventoryItem, Soul.GetDerivedStat/HasBuffDebug/AddBuff/RemoveBuff.
-- Actor.IsMoreDirty/IsBodyMoreDirty, Actor.CleanDirt(1,1) (programmatic).
-- KM-A-21: eqw, charisma, drt and cds. This build returns no value for "cha".
MineCome=MineCome or {}
local garments={'4c1f12e2-8b21-4196-a4ed-ec656e2cf7b8','d61d63bb-db4d-4f4c-ad0f-d3273e8e65b2'}
-- Tables.pak Libs/Tables/item/equipment_slot.xml:19-26. Include the
-- basic slots' other occupants as well as the two groups in the AI check.
local layers={
 {'TunicShort','TunicLong','GambesonShort','GambesonLong','Caftan','Pourpoint',
  'MailShort','MailLong','Cuirass','Brigandine','Coat','Waffenrock','Habit',
  'ArmPlate','ArmBrigandine','LeatherApron','F_SimpleDress','F_Smock'},
 {'HoseJoined','HoseLoose','LegsChain','HoseSeparate','LegsPadded','LegsBrigandine','LegsPlate'}
}
local mass={.01,.02}
local effects={
 [0]='ef90f250-505b-4662-a7cc-13fbfb8657ff',
 [6]='3af9fe14-4b0e-4ae4-845f-5b38122b7f55',
 [7]='32839653-82d6-49bc-9777-6652b6d002d7',
 [8]='ec3f52e4-d8db-40a8-844e-b4fea9f1613f',
 [9]='99c06e9d-e4cf-4d47-82cd-4e4864a9db4a',
 [10]='bc9c4ebb-ea67-4634-9b66-c9e0f7a417e0',
 [11]='5f249862-adb6-4481-87f7-32bb864b57cb',
 [12]='317497e1-bdf0-47c7-8265-6cc17eb09961',
 [13]='93740efe-7feb-4f71-ab98-bf641707ebe3',
 [14]='d4907a76-4466-4645-9504-61fb3171acdb',
 [15]='102d8a24-133d-4b02-9659-14f2f633d81e',
 [16]='74306f4b-a7fa-4358-8780-22e5aa08badd',
 [17]='38746273-2d6a-4b3e-bcbb-83eef2c2d13d',
 [18]='2cc9ff77-0b93-4f87-9b8b-6915fd935526',
 [19]='88799da7-4e00-44b2-a907-b428229a9789',
 [20]='478869f8-9c94-4b8e-a3fb-bdd970bd2ec4',
 [21]='edd0aecf-4b1f-4fc3-b64e-a81bd4821ce2',
 [22]='3f13ba76-88c3-42b0-9909-789d0a5af44a',
 [23]='68aa15da-cee1-4e92-b306-3f7b2f8625bd',
 [24]='d3551436-a59d-4de8-94ce-9e2ce85102f4',
 [25]='7aafa928-6efd-4832-8720-7bbb8a00d108',
}
-- Top-to-bottom material digits. Leather, chain, iron, gold, diamond,
-- netherite, turtle (head only). A full set scores 10,13,17,19,22 or 25.
local values={[0]=0,5,8,12,14,17,20,10}
local function score(code)
 if type(code)~='number' or code<0 or code>7666 or code~=math.floor(code) then return nil end
 if code==0 then return 0 end
 local head,body,legs,feet=math.floor(code/1000),math.floor(code/100)%10,math.floor(code/10)%10,code%10
 if body>6 or legs>6 or feet>6 then return nil end
 return 5+math.floor((values[head]*20+values[body]*35+values[legs]*30+values[feet]*15+50)/100)
end
local function valid_handle(v)
 return v~=nil and v~=__null and (type(v)=='userdata' or type(v)=='number' and v>0)
end
local function owns(p,o)
 return MineCome._gameplay_combat.active==p and p.outfit==o and player and player==p.player and
  player.id==p.player_id and player.this and player.this.id==p.player_wuid and
  player.soul==p.player_soul and player.actor==o.actor and player.inventory==o.inv and
  o.actor.EquipInventoryItem==o.equip and o.actor.UnequipInventoryItem==o.unequip and
  o.actor.CleanDirt==o.clean and o.actor.IsMoreDirty==o.dirty and o.actor.IsBodyMoreDirty==o.body and
  o.inv.CreateItem==o.create and o.inv.DeleteItem==o.delete and p.player_soul.AddBuff==o.add and
  p.player_soul.RemoveBuff==o.remove and p.player_soul.HasBuffDebug==o.has
end
local function item(p,o,k)
 if not owns(p,o) then return false end
 local id=o.items[k]
 if not id or o.inv:GetCountOfClass(k)~=1 or o.inv:FindItem(k)~=id or o.inv:HasItem(id)~=true then return false end
 local v=ItemManager.GetItem(id)
 return v and v.class==k and v.id==id and v.amount==1 and owns(p,o)
end
local function add(p,o,k)
 if not owns(p,o) or o.inv:GetCountOfClass(k)~=0 or o.inv:FindItem(k)~=nil then return false end
 local ok,created=pcall(o.inv.CreateItem,o.inv,k,1,1)
 if not owns(p,o) then return false end
 local id=o.inv:FindItem(k)
 if not valid_handle(id) then return false end
 o.items[k]=id
 if not ok or created~=true or not item(p,o,k) then return false end
 return o.actor:EquipInventoryItem(id)~=false and item(p,o,k)
end
local function remove(p,o,k)
 local id=o.items[k]
 if not id then return true end
 if not item(p,o,k) then return false end
 local ok=pcall(o.actor.UnequipInventoryItem,o.actor,id)
 if not ok or not item(p,o,k) then return false end
 pcall(o.inv.DeleteItem,o.inv,id,1)
 if not owns(p,o) or o.inv:HasItem(id)~=false or o.inv:GetCountOfClass(k)~=0 then return false end
 o.items[k]=nil
 return true
end
local function remove_pair(p,o)
 local complete=true
 for _,k in ipairs(garments)do
  local ok,done=pcall(remove,p,o,k)
  if not ok or not done then complete=false end
 end
 return complete
end
local function release_effect(p,o)
 if not o.instance then return true end
 if not owns(p,o) or not o.effect then return false end
 local soul=p.player_soul
 if soul:HasBuffDebug(o.effect)==true then
  pcall(soul.RemoveBuff,soul,o.instance)
 end
 if not owns(p,o) or soul:HasBuffDebug(o.effect)~=false then return false end
 o.instance=nil;o.effect=nil
 return true
end
local function near(v,expected)
 return type(v)=='number' and math.abs(v-expected)<.001
end
-- Zero dirt gain covers normal travel. Scripted events (including AddDirt)
-- can still set the body or individual garment dirty with drt=0. Check
-- both native predicates without invoking a wash action or charging money.
local function keep_clean(p,o)
 local body,items=o.actor:IsBodyMoreDirty(0),o.actor:IsMoreDirty(0)
 if type(body)~='boolean' or type(items)~='boolean' or not owns(p,o) then return false end
 if not body and not items then return true end
 o.actor:CleanDirt(1,1)
 return owns(p,o) and o.actor:IsBodyMoreDirty(0)==false and o.actor:IsMoreDirty(0)==false
end
-- Inventory.GetCountOfCategory counts carried items too. If Henry is
-- wearing anything of his own, reserve any ambiguous native layer. If his
-- own equipped weight is zero, a packed shirt cannot cover his torso.
local function vacant(o,layer)
 if type(o.categories)~='function' or o.inv.GetCountOfCategory~=o.categories then return false end
 for _,name in ipairs(layers[layer])do
  if o.inv:GetCountOfCategory('armor.'..name..'.*')~=0 then return false end
 end
 return true
end
local function cover(p,o)
 local soul=p.player_soul
 local weight=soul:GetDerivedStat('eqw')
 if type(weight)~='number' or not (weight>=0 and weight<1e5) then return false end
 local owned=0
 for j,k in ipairs(garments)do
  if o.items[k] then
   if not item(p,o,k) then return false end
   owned=owned+mass[j]
  end
 end
 if weight+.001<owned then return false end
 if o.checked_weight and near(weight,o.checked_weight) then return true end
 local bare=near(weight,owned)
 for j,k in ipairs(garments)do
  if not o.items[k] and (bare or vacant(o,j)) then
   if not add(p,o,k) or not near(soul:GetDerivedStat('eqw'),weight+mass[j]) then return false end
   weight=weight+mass[j]
  end
 end
 o.checked_weight=weight
 o.clothed=next(o.items)~=nil
 return owns(p,o)
end
local function confirm(p,o)
 local soul=p.player_soul
 if not owns(p,o) or not o.instance or soul:HasBuffDebug(o.effect)~=true or
    not near(soul:GetDerivedStat('cds'),0) or not near(soul:GetDerivedStat('drt'),0) then return false end
 if o.points>0 and not near(soul:GetDerivedStat('charisma'),o.points) then return false end
 if o.points>0 and not cover(p,o) then return false end
 return keep_clean(p,o)
end
local function apply(p,o,code,points)
 local soul=p.player_soul
 if not release_effect(p,o) or soul:HasBuffDebug(effects[points])~=false then return false end
 if points==0 then
  if not remove_pair(p,o) then return false end
  o.clothed=false;o.checked_weight=nil
 elseif not cover(p,o) then return false
 end
 if not owns(p,o) then return false end
 o.effect=effects[points]
 o.attempted=true
 o.instance=soul:AddBuff(o.effect)
 if not valid_handle(o.instance) then o.instance=nil;return false end
 o.attempted=nil
 o.points=points;o.code=code
 return confirm(p,o)
end
-- The native player inventory can move or discard equipment. Remove only
-- the verified loan items before opening it. Never leave stale slot results
-- behind, even on failure or if the user swaps items of identical weight.
-- The regular combat sample rechecks the new outfit after the hold ends.
function MineCome.GameplayOutfitBeforeInventory(run,m,token)
 local p=MineCome._gameplay_combat and MineCome._gameplay_combat.active
 local o=p and p.outfit
 if not o or p.run~=run or p.stopped or o.restored~=nil or not owns(p,o) or
    not m or not MineCome._gameplay_movement or MineCome._gameplay_movement.active~=m or m.run~=run or
    m.entity~=p.player or m.id~=p.player_id or not m.dialogue or m.dialogue.token~=token then return false end
 for _,k in ipairs(garments)do
  if o.items[k] and not item(p,o,k) then return false end
 end
 o.checked_weight=nil;o.check_at=0
 if not remove_pair(p,o) then return false end
 o.clothed=false
 return owns(p,o)
end
function MineCome.GameplayOutfitEnd(p)
 local o=p.outfit
 if not o then return true end
 if o.restored~=nil then return o.restored end
 local ok,released=pcall(release_effect,p,o)
 local removed=remove_pair(p,o)
 o.restored=ok and released==true and not o.attempted and removed
 return o.restored
end
-- Only the active combat callback passes a profile. Equipment remains
-- stable while KCD owns dialogue/trade. Closing and expiry still unwind.
function MineCome.GameplayOutfitSample(p,code,now)
 local points=score(code)
 if not points or type(now)~='number' or not (now>=0 and now<math.huge) or not p or p.stopped or MineCome._gameplay_combat.active~=p then return false end
 local o=p.outfit
 if not o then
  local actor,inv,soul=p.player.actor,p.player.inventory,p.player_soul
  if not actor or not inv or not soul or type(actor.CleanDirt)~='function' or
     type(actor.IsMoreDirty)~='function' or type(actor.IsBodyMoreDirty)~='function' then return false end
  o={actor=actor,inv=inv,categories=inv.GetCountOfCategory,items={},clothed=false,changes=0,check_at=0,
     equip=actor.EquipInventoryItem,unequip=actor.UnequipInventoryItem,
     clean=actor.CleanDirt,dirty=actor.IsMoreDirty,body=actor.IsBodyMoreDirty,
     create=inv.CreateItem,delete=inv.DeleteItem,add=soul.AddBuff,remove=soul.RemoveBuff,has=soul.HasBuffDebug}
  p.outfit=o
 end
 if o.restored~=nil or not owns(p,o) then return false end
 local m=MineCome._gameplay_movement and MineCome._gameplay_movement.active
 -- IsInDialog() also covers ambient remarks about the player. Waiting on
 -- that flag can leave Henry undressed for the entire remark or longer.
 if m and m.run==p.run and m.dialogue then return true end
 if code==o.code then
  if now<o.check_at then return true end
  o.check_at=now+1
  return confirm(p,o)
 end
 if points~=o.points then
  if not apply(p,o,code,points) then return false end
 else
  if not confirm(p,o) then return false end
  o.code=code
 end
 o.changes=o.changes+1;o.check_at=now+1
 return true,o
end
