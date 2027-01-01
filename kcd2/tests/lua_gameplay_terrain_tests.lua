-- Mocked inspected bindings: this verifies batching/ownership, not live terrain.
local A,B=string.rep('a',32),string.rep('b',32)
local passed=0
local function eq(a,b)assert(a==b,'got '..tostring(a)..', expected '..tostring(b))end
local function test(name,fn)local ok,err=pcall(fn);if not ok then error(name..': '..tostring(err),0)end;passed=passed+1;print('PASS '..name)end
local function fixture()
 local f={time=10,timers={},logs={},rays={},serial=0,callback=false};MineCome={};player={id=17};ent_terrain=256;ent_static=nil
 System={GetCurrTime=function()return f.time end,LogAlways=function(s)f.logs[#f.logs+1]=s end}
 Physics={RayWorldIntersection=function(origin,direction,count,mask,skip,skip2,hits)
  eq(f.callback,true);eq(count,1);eq(mask,256);eq(skip,17);eq(skip2,nil);eq(direction.x,0);eq(direction.y,0);eq(direction.z,-346)
  f.rays[#f.rays+1]=origin;eq(origin.z,281)
  if f.slow then f.time=f.time+f.slow end
  if f.miss then return 0 end
  local z=f.altitude or 56;if f.step and #f.rays==2 then z=65 end;if f.slope then z=z+((#f.rays-1)%9)*.75 end
  hits[1]={pos={x=origin.x,y=origin.y,z=z},normal={x=0,y=0,z=f.bad_normal and .1 or 1},dist=origin.z-z}
  if f.replace then player={id=17}end
  return 1
 end}
 Script={SetTimerForFunction=function(ms,name,data,paused)
  eq(paused,true);f.serial=f.serial+1;f.timers[f.serial]={name=name,data=data,ms=ms,alive=true};return f.serial
 end,KillTimer=function(id)assert(f.timers[id].alive);if f.fail_kill then return false end;f.timers[id].alive=false end}
 dofile(MINECOME_MODULE_PATH);eq(f.serial,0);eq(#f.rays,0)
 function f:begin(...)return MineCome.GameplayTerrainBegin(A,86400000,120,2040,56,...)end
 function f:fire(advance)
  local e;for i=1,self.serial do if self.timers[i].alive then e=self.timers[i];break end end;assert(e,'No timer')
  e.alive=false;self.time=self.time+(advance or e.ms/1000);self.callback=true
  local ok,err=pcall(_G[e.name],e.data);self.callback=false;assert(ok,err)
 end
 function f:reason(r)assert(self.logs[#self.logs]:find('"result":"'..r..'"',1,true),self.logs[#self.logs])end
 function f:drain(n)for _=1,n do self:fire()end end
 return f
end
test('capture is read-only, bounded and fixed to the base anchor',function()
 local f=fixture();assert(f:begin());eq(MineCome.GameplayTerrainBegin(B,1000,120,2040,56),false)
 assert(MineCome.GameplayTerrainCapture(A,1,1,-1));eq(#f.rays,0)
 f:fire();eq(#f.rays,27);eq(f.rays[1].x,124);eq(f.rays[1].y,2044)
 player.position={x=999,y=999,z=999};f:drain(2);eq(#f.rays,81);eq(f.rays[81].x,132);eq(f.rays[81].y,2052);f:reason('sampled')
 assert(f.logs[#f.logs-1]:find('"index":81',1,true));assert(f.logs[#f.logs]:find('"anchor":{"x":120,"y":2040,"z":56}',1,true))
 assert(not f.logs[#f.logs]:find('"points"',1,true));local batches=0
 for _,line in ipairs(f.logs)do assert(#line<4095,'Native log line exceeds actual engine bound');if line:find('"event":"samples"',1,true)then batches=batches+1;assert(line:find('"count":9',1,true))end end
 eq(batches,9)
 eq(MineCome.GameplayTerrainCapture(A,2,1,-1),false);eq(MineCome.GameplayTerrainCapture(A,1,0,-1),false)
 assert(MineCome.GameplayTerrainEnd(A));f:reason('explicit_stop');eq(MineCome._gameplay_terrain.active,nil)
 assert(MineCome.GameplayTerrainEnd(A));eq(#f.rays,81)
end)
test('bad terrain refuses only that tile and never publishes partial points',function()
 for _,mode in ipairs({'miss','bad_normal','step'})do
  local f=fixture();assert(f:begin());f[mode]=true;assert(MineCome.GameplayTerrainCapture(A,1,-1,0));f:fire()
  f:reason(mode=='miss' and 'terrain_miss' or mode=='step' and 'terrain_step_invalid' or 'terrain_hit_invalid')
  assert(not f.logs[#f.logs]:find('"points"',1,true));assert(MineCome._gameplay_terrain.active)
  f[mode]=false;assert(MineCome.GameplayTerrainCapture(A,2,0,1));f:drain(9);f:reason('sampled');assert(MineCome.GameplayTerrainEnd(A))
 end
end)
test('invalid requests never enter native sampling',function()
 local f=fixture();eq(MineCome.GameplayTerrainBegin('bad',1000,0,0,0),false);assert(f:begin())
 for _,p in ipairs({{1,0,0},{1,1025,0},{1,0,-1025},{1,.5,1},{0,1,0}})do eq(MineCome.GameplayTerrainCapture(A,p[1],p[2],p[3]),false)end
 assert(MineCome.GameplayTerrainCapture(A,1,1,0));eq(MineCome.GameplayTerrainCapture(A,2,0,1),false);eq(#f.rays,0)
end)
test('lease and player identity changes retire pending capture',function()
 local f=fixture();assert(f:begin());assert(MineCome.GameplayTerrainCapture(A,1,1,0));f:fire(2.1);f:reason('lease_expired');eq(#f.rays,0)
 f=fixture();assert(f:begin());assert(MineCome.GameplayTerrainCapture(A,1,1,0));f.replace=true;f:fire();f:reason('player_changed');eq(#f.rays,1)
end)
test('slow capture cannot publish after its deadline',function()
 local f=fixture();assert(f:begin());assert(MineCome.GameplayTerrainCapture(A,1,1,0));f:fire(1.6);f:reason('capture_expired');eq(#f.rays,0)
 f=fixture();assert(f:begin());assert(MineCome.GameplayTerrainCapture(A,1,1,0));f:drain(2);f.slow=.057;f:fire();f:reason('capture_expired');eq(#f.rays,81)
end)
test('stale callback cannot sample after stop or affect a replacement session',function()
 local f=fixture();assert(f:begin());local stale=f.timers[1].data;assert(MineCome.GameplayTerrainEnd(A));assert(MineCome.GameplayTerrainBegin(B,1000,120,2040,56))
 MineCome_GameplayTerrainTick(stale);eq(#f.rays,0);eq(MineCome._gameplay_terrain.active.run,B)
end)
test('timer cleanup failure is reported without renewing capture',function()
 local f=fixture();assert(f:begin());f.fail_kill=true;eq(MineCome.GameplayTerrainEnd(A),false);f:reason('timer_cleanup_failed')
 assert(f.logs[#f.logs]:find('"timers_cancelled":false',1,true));f:fire();eq(#f.rays,0)
end)
test('tile capacity includes base and rejects excess before native work',function()
 local f=fixture();assert(f:begin());MineCome._gameplay_terrain.active.tiles=32767
 assert(MineCome.GameplayTerrainCapture(A,1,1024,-1024));f:drain(3);f:reason('sampled')
 assert(MineCome.GameplayTerrainCapture(A,2,1024,-1023));f:reason('capacity_reached');eq(#f.rays,81)
 assert(MineCome._gameplay_terrain.active)
end)
test('rolling hills can exceed the old altitude and slope thresholds',function()
 local f=fixture();assert(f:begin());f.altitude=86;f.slope=true
 local stale=f.timers[1].data;assert(MineCome.GameplayTerrainCapture(A,1,42,2));MineCome_GameplayTerrainTick(stale)
 eq(#f.rays,0);f:drain(3);eq(#f.rays,81);f:reason('sampled')
 assert(f.rays[1].x==452 and f.rays[1].y==2020)
 f.altitude=281;assert(MineCome.GameplayTerrainCapture(A,2,43,2));f:fire();f:reason('terrain_hit_invalid')
end)
local function scenery_fixture()
 local f=fixture();ent_static=1;f.feet={x=12,y=34,z=52};f.spokes=0
 function player:GetWorldPos()eq(f.callback,true);if f.bad_feet then error('unavailable')end;return f.feet end
 local ground=Physics.RayWorldIntersection
 Physics.RayWorldIntersection=function(o,d,limit,mask,skip,other,hits)
  if mask==ent_terrain then return ground(o,d,limit,mask,skip,other,hits)end
  local i=f.spokes%64;local angle=((i%32)+(f.glide and i>=32 and .5 or 0))*math.pi/16
  local height=f.glide and (i<32 and .2 or .48) or (i<32 and .85 or 1.55)
  local length=f.glide and 7 or 3.5
  local x,y=math.cos(angle),math.sin(angle);f.spokes=f.spokes+1
  eq(f.callback,true);eq(limit,16);eq(mask,1);eq(skip,17);eq(other,nil)
  eq(o.x,f.feet.x);eq(o.y,f.feet.y);eq(o.z,f.feet.z+height)
  assert(math.abs(d.x-length*x)+math.abs(d.y-length*y)<1e-9);eq(d.z,0)
  local function hit(dist,nz,facing)
   local z=nz or 0;local k=(facing or -1)*math.sqrt(1-z*z)
   hits[#hits+1]={dist=dist,pos={x=o.x+dist*x,y=o.y+dist*y,z=o.z},normal={x=x*k,y=y*k,z=z}}
  end
  if i==0 and f.fault=='stop'then MineCome.GameplayTerrainEnd(A)
  elseif i==0 then hit(3);hit(.1,0,1);hit(.2,.551);hit(.049);hit(1.2346,.55)
  elseif i==1 then hit(.05)
  elseif i==2 then hit(length)
  elseif i==3 then hit(.5,1);hit(.8,-.56);hit(.05,0,1);hit(.049)
  elseif i==31 then hit(.255)
  elseif i==40 then hit(f.glide and 6.6672 or 2.5)
  elseif i==63 and f.change then f.change()
  elseif i==63 and f.fault then
   local fault=f.fault;hit(.75)
   if fault=='exception'then error('failed static ray')
   elseif fault=='normal'then hits[1].normal.z=2
   elseif fault=='position'then hits[1].pos.z=o.z+.04
   elseif fault=='distance'then hits[1].dist=0/0
   elseif fault=='beyond'then hit(length+.001)
   elseif fault=='missing'then return 2
   elseif fault=='extra'then hits[17]=hits[1]
   elseif fault=='overflow'then return 16
   elseif fault=='moved'then f.feet.y=f.feet.y+1
   elseif fault=='slow'then f.time=f.time+.101 end
  end
  return #hits
 end
 function f:movement(glide)
  self.glide=glide
  MineCome.GameplayMovementSceneryMode=function(run,owner,id,feet)
   eq(run,A);eq(owner,player);eq(id,17);eq(feet.x,f.feet.x);eq(feet.z,f.feet.z)
   local mode=f.glide
   return mode,function(again)return f.glide==mode and again.y==feet.y end
  end
 end
 return f
end
local function floor_fixture(mode)
 local f=scenery_fixture();local original=Physics.RayWorldIntersection
 f.reads=0;f.floors=0
 Physics.RayWorldIntersection=function(o,d,limit,mask,skip,other,hits)
  if d.z==0 then return original(o,d,limit,mask,skip,other,hits)end
  f.reads=f.reads+1
  if mask==256 then
   if mode=='empty' or o.y==2036 and (mode=='row' or o.x==124) then
    if mode=='ambiguous' then return 2 end
    if mode=='malformed' then hits[1]={} end
    return 0
   end
   return original(o,d,limit,mask,skip,other,hits)
  end
  eq(mask,1);eq(limit,16);eq(skip,17);eq(other,nil)
  eq(o.z,57.6);eq(d.z,-3.2);eq(o.y,2036)
  f.floors=f.floors+1
  if mode=='no_floor' then return 0 end
  if mode=='mask' then ent_static=2 end
  if mode=='exception' then error('static error')end
  if mode=='replace' then player={id=18} end
  local z=mode=='roof' and 62 or 56.375
  hits[1]={pos={x=o.x,y=o.y,z=z},normal={x=0,y=0,z=mode=='ceiling' and -1 or 1},dist=o.z-z}
  if mode=='multi' then hits[2]=hits[1];return 2 end
  return 1
 end
 return f
end
test('real static floors replace empty ground rays only with local support and bounded work',function()
 local f=floor_fixture('row');assert(f:begin(1));assert(MineCome.GameplayTerrainCapture(A,1,1,0))
 local reads=0
 for _=1,5 do f:fire();assert(f.reads-reads<=40);reads=f.reads;if not MineCome._gameplay_terrain.active.job then break end end
 eq(f.reads,126);eq(f.floors,9);f:reason('sampled')
 local line=f.logs[#f.logs]
 assert(line:find('"floor_mask":1,"floor_indices":[1,2,3,4,5,6,7,8,9],"extra_rays":45',1,true))
 local batches=0
 for _,r in ipairs(f.logs)do
  if r:find('"event":"samples"',1,true)then
   assert(r:find('"first":'..(batches*9+1)..',"count":9',1,true))
   if batches==0 then assert(r:find('"z":56.375',1,true))end
   batches=batches+1
  end
 end
 eq(batches,9);assert(MineCome.GameplayTerrainEnd(A))
end)
test('no interpolation across holes, roofs, wrong owners or uncertain static hits',function()
 for _,mode in ipairs({'disabled','empty','ambiguous','malformed','no_floor','roof','ceiling','exception','mask','multi','replace'})do
  local f=floor_fixture(mode)
  if mode=='disabled' then assert(f:begin())else assert(f:begin(1))end
  assert(MineCome.GameplayTerrainCapture(A,1,1,0));f:fire()
  f:reason(mode=='replace' and 'player_changed' or 'terrain_miss')
  if mode=='empty' or mode=='ambiguous' or mode=='disabled' or mode=='malformed' then eq(f.floors,0)else eq(f.floors,1)end
  assert(f.reads<=14)
 end
end)
test('static rings are opt-in and missing optional bindings preserve terrain',function()
 for _,mode in ipairs({'disabled','missing_mask','wrong_mask','missing_feet','throwing_feet'})do
  local f=scenery_fixture()
  if mode=='missing_mask'then ent_static=nil elseif mode=='wrong_mask'then ent_static=ent_terrain
  elseif mode=='missing_feet'then player.GetWorldPos=nil elseif mode=='throwing_feet'then f.bad_feet=true end
  eq(f:begin(2),false);if mode=='disabled'then assert(f:begin())else assert(f:begin(1))end
  f:fire();eq(f.spokes,0);eq(#f.logs,1)
  assert(MineCome.GameplayTerrainCapture(A,1,2,3));f:drain(3);eq(#f.rays,81);f:reason('sampled')
  assert(MineCome.GameplayTerrainEnd(A))
 end
end)
test('two static rings use player feet, nearest facing walls and exact millimetre packets',function()
 local f=scenery_fixture();assert(f:begin(1));eq(f.spokes,0);eq(f.serial,1)
 f:fire(.099);eq(f.spokes,0);f:fire(.001);eq(f.spokes,64);eq(#f.rays,0)
 local lo='4d3032dac'..string.rep('000',28)..'0ff'
 local hi=string.rep('000',8)..'9c4'..string.rep('000',23)
 eq(f.logs[2],'[MineComeGameplayTerrain] {"schema":1,"run":"'..A..'","event":"scenery","result":"sampled","active":true,"timers_cancelled":true,"sample":1,"center":{"x":12,"y":34,"z":52},"mask":1,"ray_count":64,"lower":"'..lo..'","upper":"'..hi..'"}')
 f.feet.x=12.199;f:fire();eq(f.spokes,64)
 f.feet.x=12.2;f:fire();eq(f.spokes,128);assert(f.logs[3]:find('"sample":2,',1,true))
 f:fire(.7);eq(f.spokes,128);f:fire(.1);eq(f.spokes,192);assert(f.logs[4]:find('"sample":3,',1,true))
 eq(f.serial,7);eq(f.timers[7].ms,100);assert(MineCome.GameplayTerrainEnd(A));eq(f.timers[7].alive,false)
end)
test('gliding uses two staggered seven-metre rings and two-millimetre distances',function()
 local f=scenery_fixture();f:movement(true);assert(f:begin(1));f:fire()
 eq(f.spokes,64);eq(#f.rays,0)
 local lo='269019dac'..string.rep('000',28)..'080'
 local hi=string.rep('000',8)..'d06'..string.rep('000',23)
 eq(f.logs[2],'[MineComeGameplayTerrain] {"schema":1,"run":"'..A..'","event":"scenery","result":"sampled","active":true,"timers_cancelled":true,"sample":1,"center":{"x":12,"y":34,"z":52},"mask":1,"ray_count":64,"lower":"'..lo..'","upper":"'..hi..'","glide":true}')
 -- A changed pose mode at unchanged feet bypasses only the idle throttle.
 f.glide=false;f:fire(.099);eq(f.spokes,64);f:fire(.001);eq(f.spokes,128)
 assert(f.logs[3]:find('"sample":2,',1,true) and not f.logs[3]:find('glide',1,true))
 assert(f.logs[3]:find('"lower":"4d3032dac',1,true))
 f:fire(.1);eq(f.spokes,128);f.glide=true;f:fire(.1);eq(f.spokes,192)
 assert(f.logs[4]:find('"sample":3,',1,true) and f.logs[4]:find('"glide":true',1,true))
 f:fire(.1);eq(f.spokes,192);assert(MineCome.GameplayTerrainEnd(A))
end)
test('unconfirmed movement and interrupted glide samples never produce a partial or fallback receipt',function()
 for _,fault in ipairs({'absent','stale','error','invalid','unverified','changed','replaced','beyond'})do
  local f=scenery_fixture();f:movement(true);assert(f:begin(1))
  if fault=='absent' then MineCome._gameplay_movement={};MineCome.GameplayMovementSceneryMode=nil
  elseif fault=='stale' then MineCome.GameplayMovementSceneryMode=function()return nil end
  elseif fault=='error' then MineCome.GameplayMovementSceneryMode=function()error('movement unavailable')end
  elseif fault=='invalid' then MineCome.GameplayMovementSceneryMode=function()return 1,function()return true end end
  elseif fault=='unverified' then MineCome.GameplayMovementSceneryMode=function()return true end
  elseif fault=='changed' then f.change=function()f.glide=false end
  elseif fault=='replaced' then f.change=function()MineCome.GameplayMovementSceneryMode=function()return nil end end
  else f.fault='beyond' end
  f:fire();assert(#f.logs==1,fault..' published scenery');eq(f.spokes,(f.change or f.fault) and 64 or 0)
  f.change=nil;f.fault=nil;f:movement(true);f:fire()
  eq(#f.logs,2);assert(f.logs[2]:find('"sample":1,',1,true));assert(MineCome.GameplayTerrainEnd(A))
 end
end)
test('a malformed last spoke discards both rings and consumes no sample number',function()
 for _,fault in ipairs({'exception','normal','position','distance','beyond','missing','extra','overflow','moved','slow'})do
  local f=scenery_fixture();f.fault=fault;assert(f:begin(1));f:fire()
  eq(f.spokes,64);eq(#f.logs,1);eq(f.timers[2].ms,100);assert(MineCome.GameplayTerrainHeartbeat(A))
  f.fault=nil;f:fire();eq(f.spokes,128);eq(#f.logs,2);assert(f.logs[2]:find('"sample":1,',1,true))
  assert(MineCome.GameplayTerrainEnd(A))
 end
end)
test('scenery preserves ground row scheduling, lease expiry and stop ownership',function()
 local f=scenery_fixture();f.fault='exception';assert(f:begin(1));local stale=f.timers[1].data
 assert(MineCome.GameplayTerrainCapture(A,1,1,1));MineCome_GameplayTerrainTick(stale);eq(f.spokes,0)
 f:fire(.1);eq(#f.rays,27);eq(f.spokes,64);eq(f.timers[3].ms,1)
 f.fault=nil;f:drain(2);eq(#f.rays,81);eq(f.spokes,64);assert(f.logs[#f.logs]:find('"event":"captured"',1,true))
 f:fire();eq(f.spokes,128);assert(f.logs[#f.logs]:find('"sample":1,',1,true))
 f:fire(1.9);f:reason('lease_expired');eq(f.spokes,128);eq(MineCome._gameplay_terrain.active,nil)
 f=scenery_fixture();f.fault='stop';assert(f:begin(1));f:fire();eq(f.spokes,1);eq(f.serial,1);eq(#f.logs,2);f:reason('explicit_stop')
end)
print('PASS '..passed..' gameplay terrain Lua checks')
