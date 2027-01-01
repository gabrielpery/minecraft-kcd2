-- SPDX-License-Identifier: GPL-3.0-or-later
-- Real outfit module and both shipped table parts, simulated engine bindings.
local root=assert(MINECOME_MODULE_PATH:match('^(.*)[/\\]gameplay[/\\]'))
local function table_part(path)
 local f=assert(io.open(root..'/lua/data/Libs/Tables/'..path,'rb'))
 local text=f:read('*a');f:close();return text
end
local upper,lower
local mass,effects={},{}
local count=0
for row in table_part('item/item__minecome.xml'):gmatch('<Armor%s+([^>]+)>')do
 local k=assert(row:match('Id="([%x%-]+)"'))
 assert(not mass[k] and row:find('DisplayInShop="false"') and row:find('Price="0"'))
 for _,kind in ipairs({'Stab','Smash','Slash'})do assert(row:find('Defense'..kind..'="0"'))end
 mass[k]=assert(tonumber(row:match('Weight="(.-)"')))
 if row:find('Clothing="TunicShort')then upper=k end
 if row:find('Clothing="HoseJoined')then lower=k end
 count=count+1
end
assert(upper and lower and count==2 and mass[upper]==.01 and mass[lower]==.02)
count=0
for row in table_part('rpg/buff__minecome.xml'):gmatch('<buff%s+([^>]+)>')do
 local k=assert(row:match('buff_id="([%x%-]+)"'))
 local value=assert(tonumber(row:match('buff_name="minecome_outfit_(%d+)"')))
 assert(not effects[k] and not mass[k] and row:find('is_persistent="false"'))
 local params=assert(row:match('buff_params="([^"]+)"'))
 assert(params==(value==0 and '' or 'charisma='..value..',')..'cds=0,drt=0')
 effects[k]=value;count=count+1
end
assert(count==21)
dofile(MINECOME_MODULE_PATH)
local sample,finish=MineCome.GameplayOutfitSample,MineCome.GameplayOutfitEnd
local function fixture()
 local inv,actor,soul={},{},{}
 local f={bag={},worn={},fx={},serial=100,creates=0,adds=0,removes=0,deletes=0,cleans=0,foreign=0,dirty=false,body=false}
 function inv:GetCountOfClass(k)return f.bag[k] and 1 or 0 end
 function inv:GetCountOfCategory(path)
  f.queries=(f.queries or 0)+1
  if f.unreadable then return nil end
  local key=assert(path:match('^armor%.([%w_]+)%.%*$'))
  return f.categories and f.categories[key] or 0
 end
 function inv:FindItem(k)return f.bag[k] end
 function inv:HasItem(id)for _,v in pairs(f.bag)do if v==id then return true end end;return false end
 function inv:CreateItem(k,quality,amount)
  assert(mass[k] and not f.bag[k] and quality==1 and amount==1)
  if k==f.reject then return false end
  f.creates=f.creates+1;f.serial=f.serial+1;f.bag[k]=f.serial
  if k==f.throw_create then error('after create')end
  return true
 end
 ItemManager={GetItem=function(id)
  for k,v in pairs(f.bag)do if v==id then return {id=id,class=k,amount=f.split or 1}end end
 end}
 function actor:EquipInventoryItem(id)
  local k=ItemManager.GetItem(id).class
  if k==f.fail_equip then return false end
  if k~=f.skip then f.worn[id]=mass[k] end
 end
 function actor:UnequipInventoryItem(id)f.worn[id]=nil end
 function inv:DeleteItem(id,amount)
  local k=ItemManager.GetItem(id).class
  assert(amount==1 and not f.worn[id] and id>100)
  if k==f.cannot_delete then return false end
  f.bag[k]=nil;f.deletes=f.deletes+1
 end
 function actor:IsBodyMoreDirty(v)assert(v==0);return f.body end
 function actor:IsMoreDirty(v)assert(v==0);return f.dirty end
 function actor:CleanDirt(a,b)
  assert(a==1 and b==1 and (f.body or f.dirty));f.cleans=f.cleans+1
  if not f.stuck then f.dirty=false;f.body=false end
 end
 function soul:HasBuffDebug(k)return f.fx[k]~=nil end
 function soul:AddBuff(k)
  assert(effects[k] and not f.fx[k]);f.adds=f.adds+1
  f.serial=f.serial+1;f.fx[k]=f.serial
  if not f.no_handle then return f.serial end
 end
 function soul:RemoveBuff(id)
  assert(id>100)
  for k,v in pairs(f.fx)do
   if v==id and not f.cannot_remove then f.fx[k]=nil;f.removes=f.removes+1;return end
  end
 end
 function soul:GetDerivedStat(stat)
  if stat=='eqw' then local w=f.foreign;for _,m in pairs(f.worn)do w=w+m end;return w end
  if stat=='charisma' then return f.mismatch or effects[next(f.fx)] end
  assert(stat=='drt' or stat=='cds');return next(f.fx) and 0 or .2
 end
 player={id=42,this={id=43},actor=actor,inventory=inv,soul=soul,human={IsInDialog=function()return true end}}
 local p={player=player,player_id=42,player_wuid=43,player_soul=soul,run=string.rep('b',32)}
 MineCome._gameplay_combat={active=p};MineCome._gameplay_movement={active={run=p.run}}
 f.p=p;return f,p
end
local function clean(f,p)
 p.stopped=true
 assert(finish(p) and finish(p) and not next(f.worn) and not next(f.fx) and not next(f.bag))
 assert(f.creates==f.deletes and f.adds==f.removes)
end
-- Every supported combination, including an empty body (e.g. Elytra),
-- the turtle shell in the head slot, and all incomplete or mixed sets.
do
 local f,p=fixture()
 local weight={[0]=0,5,8,12,14,17,20,10}
 local seen={}
 for h=0,7 do for c=0,6 do for l=0,6 do for b=0,6 do
  local code=h*1000+c*100+l*10+b
  local ok,o=sample(p,code,code);assert(ok and o and o.code==code)
  local expected=code==0 and 0 or 5+math.floor((4*weight[h]+7*weight[c]+6*weight[l]+3*weight[b]+10)/20)
  assert(effects[o.effect]==expected and o.points==expected and o.clothed==(code~=0))
  seen[expected]=true
 end end end end
 for _,value in pairs(effects)do assert(seen[value])end
 assert(f.creates==2 and p.outfit.changes==2744 and f.cleans==0)
 clean(f,p)
end
do
 local f,p=fixture()
 for _,code in ipairs({'5555',-1,7,70,700,8000,6070,7667,1.2,math.huge,0/0,false})do
  assert(not sample(p,code,0))
 end
 assert(not sample(p,nil,1) and not sample(p,10,0/0) and not p.outfit)
 assert(sample(p,100,1) and p.outfit.points==7)
 -- A background remark is not a player conversation. Only the handoff
 -- freezes changes in an actual conversation, skill check or trade.
 local m=MineCome._gameplay_movement.active;m.dialogue={}
 assert(sample(p,0,2) and p.outfit.code==100)
 m.dialogue=nil
 assert(sample(p,7000,3) and p.outfit.code==7000 and f.adds==1)
 assert(sample(p,5555,4) and p.outfit.points==22 and f.creates==2)
 f.dirty=true
 assert(sample(p,5555,4.1) and f.cleans==0)
 assert(sample(p,5555,5) and not f.dirty and f.cleans==1)
 f.body=true
 assert(sample(p,0,6) and f.cleans==2 and not f.body and not next(f.bag))
 assert(sample(p,0,7) and f.cleans==2)
 clean(f,p)
end
do
 local f,p=fixture()
 f.foreign=3.5
 f.categories={TunicShort=1,HoseLoose=1}
 assert(sample(p,6666,1) and f.creates==0 and p.outfit.points==25)
 assert(not p.outfit.clothed and sample(p,0,2) and f.foreign==3.5)
 clean(f,p)
end
for _,case in ipairs({
 {{Cap=1},true,true},{{BootsKnee=1},true,true},
 {{TunicShort=1},false,true},{{HoseJoined=1},true,false},
 {{HoseSeparate=1},true,false},{{LeatherApron=1},false,true},
 {{GambesonLong=1,Cuirass=1},false,true},{{LegsChain=1},true,false},
 {{F_Smock=1,HoseLoose=1},false,false},{{MailShort=1,LegsPlate=1},false,false}
})do
 local f,p=fixture()
 f.foreign=3;f.categories=case[1]
 assert(sample(p,500,1))
 assert((f.bag[upper]~=nil)==case[2] and (f.bag[lower]~=nil)==case[3])
 local q,c=f.queries,f.creates
 assert(sample(p,100,2) and sample(p,100,4) and f.queries==q and f.creates==c)
 assert(sample(p,0,6) and not next(f.bag) and f.foreign==3)
 clean(f,p)
end
do
 local f,p=fixture()
 f.categories={TunicShort=1,HoseJoined=1} -- packed, zero worn weight
 assert(sample(p,5555,0) and f.creates==2 and not f.queries)
 clean(f,p)
end
do
 local f,p=fixture()
 f.foreign=1;f.categories={TunicLong=1}
 assert(sample(p,5555,0) and not f.bag[upper] and f.bag[lower])
 f.foreign=0 -- native outfit removed while the Minecraft profile is unchanged
 assert(sample(p,5555,1) and f.bag[upper] and f.creates==2)
 clean(f,p)
end
do
 local f,p=fixture();f.foreign=2;f.unreadable=true
 assert(sample(p,1111,1) and f.creates==0 and p.outfit.points==10)
 clean(f,p)
end
do
 local f,p=fixture();f.foreign=10;f.skip=lower
 assert(not sample(p,3333,1)) -- overall weight alone cannot prove the loan equipped
 clean(f,p)
end
for _,problem in ipairs({'reject','throw_create','fail_equip','skip'})do
 local f,p=fixture();f[problem]=lower
 assert(not sample(p,1111,1))
 clean(f,p)
end
for _,problem in ipairs({'mismatch','stuck'})do
 local f,p=fixture()
 assert(sample(p,6666,1))
 f[problem]=1;f.body=true
 assert(not sample(p,6666,2))
 clean(f,p)
end
do
 local f,p=fixture()
 f.bag[lower]=5
 assert(not sample(p,3333,1) and finish(p))
 assert(not f.bag[upper] and f.bag[lower]==5 and f.deletes==1)
end
do
 local f,p=fixture()
 assert(sample(p,3333,1));f.bag[upper]=3
 assert(not sample(p,3333,2) and not finish(p))
 assert(f.bag[upper]==3 and not f.bag[lower] and f.deletes==1)
end
for _,problem in ipairs({'cannot_delete','no_handle','cannot_remove','split'})do
 local f,p=fixture()
 if problem=='no_handle' then f.no_handle=true;assert(not sample(p,6666,1))
 else assert(sample(p,6666,1));f[problem]=problem=='split' and 2 or lower end
 assert(not finish(p))
 if problem=='no_handle' or problem=='cannot_remove' then assert(f.deletes==2 and next(f.fx))end
 if problem=='cannot_delete' then assert(f.deletes==1 and f.bag[lower])end
 if problem=='split' then assert(f.deletes==0)end
end
for _,fn in ipairs({
 function()player.id=8 end,function()player.this.id=11 end,
 function()player.inventory={}end,function()player.actor={}end,
 function()player.soul={}end,function()MineCome._gameplay_combat.active={}end,
 function()player.actor.CleanDirt=nil end,function()player.inventory.DeleteItem=nil end,
 function()player.soul.RemoveBuff=nil end,
})do
 local f,p=fixture();assert(sample(p,2222,1))
 fn();f.body=true
 assert(not sample(p,5555,2) and not finish(p))
 assert(f.deletes==0 and f.removes==0 and f.cleans==0)
end
do
 local f,p=fixture();assert(sample(p,4444,1))
 local key=p.outfit.effect
 f.fx[key]=6 -- same class, foreign instance
 assert(not finish(p) and f.removes==0 and f.fx[key]==6)
 local q,t=fixture();q.fx[key]=7
 assert(not sample(t,4444,1) and finish(t) and q.fx[key]==7 and q.creates==0)
end
-- Opening Henry's inventory removes only the loans and freezes their
-- renewal. Re-evaluate the layers even after a same-weight change.
do
 local f,p=fixture()
 local m=MineCome._gameplay_movement.active
 m.entity=player;m.id=player.id
 local suspend=MineCome.GameplayOutfitBeforeInventory
 f.foreign=1;f.categories={TunicShort=1}
 assert(sample(p,5555,1) and f.bag[lower] and not f.bag[upper])
 assert(not suspend(p.run,m,1))
 m.dialogue={token=1}
 assert(not suspend(p.run,m,2) and not suspend(string.rep('c',32),m,1))
 f.split=2;assert(not suspend(p.run,m,1) and f.deletes==0);f.split=nil
 assert(suspend(p.run,m,1) and not next(f.bag) and f.foreign==1)
 assert(sample(p,5555,1.1) and not next(f.bag) and f.adds==1 and not p.outfit.clothed)
 f.categories={HoseJoined=1};m.dialogue=nil
 assert(sample(p,5555,1.13) and not f.bag[lower] and f.bag[upper] and p.outfit.clothed)
 assert(f.foreign==1 and f.adds==1 and f.creates==2)
 m.dialogue={token=7}
 assert(suspend(p.run,m,7))
 clean(f,p)
end
print('PASS 2744 outfit combinations, native table cross-check, hygiene, conversation freeze, ownership and rollback (simulated engine)')
