-- SPDX-License-Identifier: GPL-3.0-or-later
-- Sustained read-only terrain acquisition. The inspected RayWorldIntersection
-- signature/ent_terrain evidence is the same as probes/ground_extension.lua:
-- kcd2-mod-docs9cb0675 script_bind_2025_01_14 and installed PressurizedObject.lua
--308-310. Script timers use the existing gameplay movement/blocks binding.
-- Fixed world anchor, at most three nine-point rows per frame, no world writes.
-- Optional static rays: Entity.GetWorldPos (script_bind_2025_01_14,
-- also probes/ground_extension.lua:55-56), installed Data/Scripts.pak
-- Cloth.lua:82 ent_static and PressurizedObject.lua:308-310 range/skip IDs.
MineCome = MineCome or {}
MineCome._gameplay_terrain = MineCome._gameplay_terrain or {}
local state=MineCome._gameplay_terrain
local LEASE,ROWS,CAPACITY,OFFSET=2,3,32768,1024
local function finite(v)return type(v)=='number' and v==v and v>-math.huge and v<math.huge end
local function integer(v,a,b)return finite(v) and v==math.floor(v) and v>=a and v<=b end
local function token(v)return type(v)=='string' and #v==32 and v:match('^[0-9a-f]+$')~=nil end
local function vector(v)return type(v)=='table' and finite(v.x) and finite(v.y) and finite(v.z) and math.abs(v.x)<10000000 and math.abs(v.y)<10000000 and math.abs(v.z)<10000000 end
local function clock()local ok,v=pcall(System.GetCurrTime);if ok and finite(v) and v>=0 then return v end end
local function number(v)return finite(v) and string.format('%.17g',v) or 'null'end
local function emit(p,event,result,job,first)
 local s='[MineComeGameplayTerrain] {"schema":1,"run":"'..p.run..'","event":"'..event..'","result":"'..result..'","active":'..tostring(state.active==p and not p.stopped)..',"timers_cancelled":'..tostring(p.timer==nil)
 if event=='scenery' then
  local c=job.center
  s=s..',"sample":'..job.sample..',"center":{"x":'..number(c.x)..',"y":'..number(c.y)..',"z":'..number(c.z)..'}'
  s=s..',"mask":'..number(job.mask)..',"ray_count":64,"lower":"'..job.lower..'","upper":"'..job.upper..'"'
  if job.glide then s=s..',"glide":true' end
 elseif job then
  s=s..',"request":'..job.id..',"tx":'..job.tx..',"tz":'..job.tz..',"ray_count":'..job.rays..',"mask":'..number(p.mask)
  if event=='captured' then
   s=s..',"anchor":{"x":'..number(p.x)..',"y":'..number(p.y)..',"z":'..number(p.z)..'}'
   if job.floors then
    s=s..',"floor_mask":'..number(p.scenery.mask)..',"floor_indices":['..table.concat(job.floors,',')..'],"extra_rays":'..job.extra
   end
  elseif event=='samples' then
   -- The native log truncates individual lines at4095 bytes. Nine samples fit
   -- below that bound; the final header commits the otherwise private batches.
   s=s..',"first":'..first..',"count":'..(#job.points-first+1)..',"points":['
   for i=first,#job.points do local q=job.points[i]
    if i>first then s=s..','end
    s=s..'{"index":'..i..',"x":'..number(q.x)..',"y":'..number(q.y)..',"z":'..number(q.z)..',"nx":'..number(q.nx)..',"ny":'..number(q.ny)..',"nz":'..number(q.nz)..'}'
   end
   s=s..']'
  end
 end
 local ok,v=pcall(System.LogAlways,s..'}');return ok and v~=false
end
local function schedule(p,ms)
 if p.timer~=nil then return true end
 local data={owner=p};local ok,id=pcall(Script.SetTimerForFunction,ms,'MineCome_GameplayTerrainTick',data,true)
 if not ok or id==nil or id==false then return false end;p.timer=id;p.timer_data=data;return true
end
local function stop(p,why)
 if p.stopped then return true end
 p.stopped=true;p.reason=why;p.job=nil
 if p.timer~=nil then local ok,v=pcall(Script.KillTimer,p.timer);if not ok or v==false then p.reason='timer_cleanup_failed'else p.timer=nil end;p.timer_data=nil end
 state.active=nil;state.last=p;emit(p,'terminal',p.reason);return p.reason==why
end
local function valid(p)
 local t=clock()
 if not t or t<p.last_clock or t>=p.deadline or t-p.received>LEASE then return false,'lease_expired'end
 if player~=p.player or player.id~=p.player_id then return false,'player_changed'end
 p.last_clock=t;return true,nil,t
end
function MineCome.GameplayTerrainBegin(run,duration_ms,x,y,z,scenery)
 if not token(run) or not integer(duration_ms,1000,86400000) or not vector({x=x,y=y,z=z}) or math.abs(x)>9991803 or math.abs(y)>9991803 or math.abs(z)>9999746 then return false,'invalid_identity_or_anchor'end
 if scenery~=nil and scenery~=1 then return false,'invalid_scenery'end
 if state.active then return false,'session_owned'end
 if not System or type(System.LogAlways)~='function' or type(System.GetCurrTime)~='function' or not Physics or type(Physics.RayWorldIntersection)~='function' or not Script or type(Script.SetTimerForFunction)~='function' or type(Script.KillTimer)~='function' then return false,'api_unavailable'end
 if not player or player.id==nil then return false,'player_unavailable'end
 if not integer(ent_terrain,1,2147483647) then return false,'terrain_mask_unavailable'end
 local t=clock();if not t then return false,'clock_unavailable'end
 local p={run=run,x=x,y=y,z=z,deadline=t+duration_ms/1000,received=t,last_clock=t,player=player,player_id=player.id,mask=ent_terrain,seen={['0:0']=true},tiles=1,sequence=0}
 if scenery==1 and integer(ent_static,1,2147483647) and ent_static~=p.mask and type(player.GetWorldPos)=='function'then
  p.scenery={mask=ent_static,sample=0,checked=t}
 end
 state.active=p;if not schedule(p,100)then state.active=nil;return false,'timer_unavailable'end
 emit(p,'begin','ready');return true
end
function MineCome.GameplayTerrainHeartbeat(run)
 local p=state.active;if not p or p.run~=run then return false,'session_missing'end
 local ok,why,t=valid(p);if not ok then stop(p,why);return false,why end;p.received=t;return true
end
function MineCome.GameplayTerrainCapture(run,request,tx,tz)
 local p=state.active;if not p or p.run~=run then return false,'session_missing'end
 if not integer(request,1,1000000) or request<=p.sequence or not integer(tx,-OFFSET,OFFSET) or not integer(tz,-OFFSET,OFFSET) or p.seen[tx..':'..tz] or p.job then return false,'request_or_capacity'end
 local ok,why=MineCome.GameplayTerrainHeartbeat(run);if not ok then return false,why end
 p.sequence=request;p.seen[tx..':'..tz]=true
 local job={id=request,tx=tx,tz=tz,points={},rays=0,extra=0,started=p.last_clock}
 if p.tiles>=CAPACITY then emit(p,'refused','capacity_reached',job);return true end
 -- Don't wait up to 100 ms for the idle heartbeat before starting a tile.
 -- The callback identity check also retires a late tick of the old timer.
 if p.timer~=nil then
  local cancelled,v=pcall(Script.KillTimer,p.timer)
  if not cancelled or v==false then stop(p,'timer_cleanup_failed');return false,'timer_cleanup_failed'end
  p.timer=nil;p.timer_data=nil
 end
 p.job=job
 if not schedule(p,1)then stop(p,'timer_unavailable');return false,'timer_unavailable'end
 return true
end
local function matches_axis(hit,expected)
 local delta=math.abs(hit-expected)
 if delta<=.0001 then return true end
 -- The hit vector is a float32. At 2048 metres one half-ULP already
 -- exceeds .0001. Only the closest representable hit may exceed it.
 local magnitude=math.abs(expected);local unit=.000244140625
 if magnitude<2048 then return false end
 while magnitude>=4096 do magnitude=magnitude*.5;unit=unit*2 end
 return delta<=unit*.5 and hit/unit==math.floor(hit/unit)
end
-- A genuine empty terrain query is the only reason to try another mask.
-- An invalid or ambiguous native reply never supplies ground.
local function ground_hit(p,x,y,z,length,mask,limit,min_up)
 local hits={}
 local ok,count=pcall(Physics.RayWorldIntersection,{x=x,y=y,z=z},{x=0,y=0,z=-length},limit,mask,p.player_id,nil,hits)
 if ok and count==0 and next(hits)==nil then return nil,'empty'end
 if not ok or count~=1 or type(hits[1])~='table' or hits[2]~=nil then return nil,'terrain_miss'end
 local h=hits[1];if not vector(h.pos) or not vector(h.normal) or not finite(h.dist) or h.dist<0 or h.dist>length then return nil,'terrain_hit_invalid'end
 local n=h.normal;local norm=n.x*n.x+n.y*n.y+n.z*n.z
 if math.abs(norm-1)>.05 or n.z<min_up or not matches_axis(h.pos.x,x) or not matches_axis(h.pos.y,y) or h.pos.z-p.z< -120 or h.pos.z-p.z>224 or math.abs(z-h.pos.z-h.dist)>.05 then return nil,'terrain_hit_invalid'end
 return h
end
local axes={{1,0},{0,1},{-1,0},{0,-1}}
local function floor_hit(p,job,x,y,index)
 -- Paths and buildings can cut holes in ent_terrain. Casting ent_static
 -- from above the map would return a roof. Only search around the local
 -- terrain and keep the actual hit at this XY, never a neighbour's height.
 -- Probe in world space so both tiles at a shared edge use identical rays.
 local function owned()
  return state.active==p and p.job==job and player==p.player and player.id==p.player_id and ent_terrain==p.mask and p.scenery and ent_static==p.scenery.mask
 end
 if not owned() then return end
 local levels={}
 for radius=1,3 do
  for i=1,4 do
   local offset=axes[i]
   local h,why=ground_hit(p,x+radius*offset[1],y+radius*offset[2],p.z+225,346,p.mask,1,.1)
   job.extra=job.extra+1
   if not owned() or not h and why~='empty' then return end
   if h then levels[#levels+1]=h.pos.z end
  end
  if #levels>=2 then break end
 end
 if #levels<2 then return end
 table.sort(levels)
 local center=(levels[math.ceil(#levels/2)]+levels[math.floor(#levels/2)+1])*.5
 if levels[#levels]-levels[1]>4 then return end
 job.extra=job.extra+1
 local floor=ground_hit(p,x,y,center+1.6,3.2,p.scenery.mask,16,.7)
 if not owned() or not floor or floor.dist<.02 or math.abs(floor.pos.z-center)>1.6 then return end
 job.floors=job.floors or {};job.floors[#job.floors+1]=index
 return floor
end
local function ray(p,job,index)
 local row=math.floor((index-1)/9);local col=(index-1)%9
 local x,y=p.x+(8*job.tx+col-4),p.y+(-8*job.tz+row-4)
 job.rays=job.rays+1
 local h,why=ground_hit(p,x,y,p.z+225,346,p.mask,1,.1)
 if why=='empty' then
  h=floor_hit(p,job,x,y,index);why='terrain_miss'
 end
 if not h then return nil,why end
 local n=h.normal
 -- Preserve the requested lattice, as ground_patch.lua does. The engine hit
 -- vector rounds XY to float precision; only height and normal are sampled.
 local q={x=x,y=y,z=h.pos.z,nx=n.x,ny=n.y,nz=n.z}
 if col>0 and math.abs(q.z-job.points[index-1].z)>8 or row>0 and math.abs(q.z-job.points[index-9].z)>8 then return nil,'terrain_step_invalid'end
 return q
end
local function squared_distance(a,b)
 return (a.x-b.x)^2+(a.y-b.y)^2+(a.z-b.z)^2
end
local function scenery_owned(p)
 return state.active==p and player==p.player and player.id==p.player_id and ent_static==p.scenery.mask
end
local function scenery_ring(p,center,glide,upper)
 -- The same 12-bit field covers twice the range in two-millimetre
 -- units. Stagger only the upper glide spokes between the lower ones.
 local height=glide and (upper and .48 or .20) or (upper and 1.55 or .85)
 local length=glide and 7 or 3.5
 local units=glide and 500 or 1000
 local offset=glide and upper and math.pi/32 or 0
 local z=center.z+height;local ring={}
 for i=0,31 do
  local theta=2*math.pi*i/32+offset;local dx,dy=math.cos(theta),math.sin(theta)
  local hits={};local count=Physics.RayWorldIntersection({x=center.x,y=center.y,z=z},{x=length*dx,y=length*dy,z=0},16,p.scenery.mask,p.player_id,nil,hits)
  -- A full buffer may hide a nearer contact. Discard the entire scan if
  -- the count, the returned entries, or any native contact is ambiguous.
  if not scenery_owned(p) or not integer(count,0,15)then return nil end
  for key in pairs(hits)do if not integer(key,1,count)then return nil end end
  local nearest
  for j=1,count do
   local h=hits[j]
   if type(h)~='table' or not finite(h.dist) or h.dist<0 or h.dist>length or not vector(h.pos) or not vector(h.normal)then return nil end
   local n,d=h.normal,h.dist
   if math.abs(n.x*n.x+n.y*n.y+n.z*n.z-1)>.05 or
    squared_distance(h.pos,{x=center.x+dx*d,y=center.y+dy*d,z=z})>.03^2 then return nil end
   if d>=.05 and math.abs(n.z)<=.55 and dx*n.x+dy*n.y<0 and (not nearest or d<nearest)then nearest=d end
  end
  ring[i+1]=string.format('%03x',math.floor((nearest or 0)*units+.5))
 end
 return table.concat(ring)
end
local function sample_scenery(p,t)
 local s=p.scenery
 if t-s.checked<.1-1e-9 then return end
 s.checked=t
 if not scenery_owned(p) or type(p.player.GetWorldPos)~='function'then return end
 local feet=p.player:GetWorldPos()
 if not scenery_owned(p) or not vector(feet) then return end
 local center={x=feet.x,y=feet.y,z=feet.z}
 local mode=MineCome.GameplayMovementSceneryMode
 local glide,current,scan_z=false,nil,nil
 if mode~=nil then
  if type(mode)~='function' then return end
  glide,current,scan_z=mode(p.run,p.player,p.player_id,center)
  if type(glide)~='boolean' or type(current)~='function' then return end
 elseif MineCome._gameplay_movement~=nil then return end
 -- Elevation is a query hint only. X/Y and ownership always refer to the actual player.
 local observed=center.z
 if scan_z~=nil then
  if not glide or not finite(scan_z) or math.abs(scan_z-observed)>3 then return end
  center.z=scan_z
 end
 if s.center and s.glide==glide and t-s.time<(glide and .25 or .8)-1e-9 and
  squared_distance(center,s.center)<(glide and .05 or .2)^2-1e-9 then return end
 local lower=scenery_ring(p,center,glide,false);if not lower then return end
 local upper=scenery_ring(p,center,glide,true);if not upper then return end
 local again=p.player:GetWorldPos()
 if MineCome.GameplayMovementSceneryMode~=mode or current and current(again)~=true then return end
 local ended=clock()
 if not vector(again) or squared_distance({x=center.x,y=center.y,z=observed},again)>.03^2 or not ended or ended<t or ended-t>.1 or
  ended>=p.deadline or ended-p.received>LEASE or not scenery_owned(p)then return end
 local sample=s.sample+1
 if emit(p,'scenery','sampled',{sample=sample,center=center,mask=s.mask,lower=lower,upper=upper,glide=glide})then
  s.sample=sample;s.center=center;s.time=t;s.glide=glide
 end
end
function MineCome_GameplayTerrainTick(data)
 if type(data)~='table' then return end;local p=data.owner
 if not p or state.active~=p or p.timer_data~=data then return end;p.timer=nil;p.timer_data=nil
 local ok,why,t=valid(p);if not ok then stop(p,why);return end
 local job=p.job
 if job then
  if t-job.started>1.5 then emit(p,'refused','capture_expired',job);p.job=nil
  else
   -- Charge the supporting rays to this frame as well. Finish at most
   -- one point already started at the budget (27 + 13 rays maximum).
   local budget=job.rays+job.extra+9*ROWS
   for _=1,ROWS do
    local first=math.floor(#job.points/9)*9+1
    for index=#job.points+1,first+8 do
     if job.rays+job.extra>=budget then break end
     local q,reason=ray(p,job,index)
     if player~=p.player or player.id~=p.player_id then stop(p,'player_changed');return end
     if not q then emit(p,'refused',reason,job);p.job=nil;break end
     job.points[index]=q
    end
    if p.job~=job or #job.points<first+8 then break end
    local alive,expired,finished=valid(p);if not alive then stop(p,expired);return end
    if finished-job.started>1.5 then emit(p,'refused','capture_expired',job);p.job=nil;break
    elseif not emit(p,'samples','sampling',job,first)then stop(p,'log_failed');return
    elseif #job.points==81 then p.tiles=p.tiles+1;emit(p,'captured','sampled',job);p.job=nil;break end
   end
  end
 end
 -- Optional native failures must not cancel a tile, renew the lease or
 -- prevent the existing timer from being scheduled or stopped.
 if p.scenery then pcall(sample_scenery,p,p.last_clock)end
 if state.active==p and not schedule(p,p.job and 1 or 100)then stop(p,'timer_unavailable')end
end
function MineCome.GameplayTerrainEnd(run)
 local p=state.active
 if not p then if state.last and state.last.run==run then emit(state.last,'terminal',state.last.reason);return true end;return false,'session_missing'end
 if p.run~=run then return false,'session_owned'end;return stop(p,'explicit_stop')
end
