-- SPDX-License-Identifier: GPL-3.0-or-later
-- Sustained owned pose follower. Inspected APIs and guards are the same as
-- probes/movement_probe.lua: Entity.SetWorldPos/GetWorldPos/GetVelocity,
-- actor/player/human state getters, System camera/time getters and Script timers.
-- Opted-in world rendering also uses actor.GetHeadPos/GetHeadDir and
-- CryAction.SetViewCamera/ResetToNormalCamera, inspected in
-- kcd2-mod-docs 9cb0675 cube.xml:14-38 and actor binding pages. Live independent
-- look receipt: runtime/evidence/perspective-probe-20261108-114140-eaea0d0b798e4e388046162f9b311759.
-- No physics, input, health, velocity or control-state writes.
-- WorldBlocks owns an initially visible character slot 0. Hide only that
-- renderer until releasing ownership, including a native dialogue handoff.
-- BasicActor.lua:203 loads slot0; inspected CScriptBindEntity__DrawSlot and
-- IsSlotValid/IsSlotCharacter/IsHidden bindings provide render-only suppression.
-- There is no draw-flag getter: this does not preserve third-party hidden flags.
MineCome = MineCome or {}
MineCome._gameplay_movement = MineCome._gameplay_movement or {}
local state = MineCome._gameplay_movement
local LEASE, SMOOTH, LIMIT = 0.4, 0.1, 10000000
local function finite(v) return type(v)=="number" and v==v and v>-math.huge and v<math.huge end
local function token(v) return type(v)=="string" and #v==32 and v:match("^[0-9a-f]+$")~=nil end
local function vector(v) return type(v)=="table" and finite(v.x) and finite(v.y) and finite(v.z) and math.abs(v.x)<LIMIT and math.abs(v.y)<LIMIT and math.abs(v.z)<LIMIT end
local function copy(v) return vector(v) and {x=v.x,y=v.y,z=v.z} or nil end
local function distance(a,b) if not vector(a) or not vector(b) then return math.huge end return math.sqrt((a.x-b.x)^2+(a.y-b.y)^2+(a.z-b.z)^2) end
local function dot(a,b)return a.x*b.x+a.y*b.y+a.z*b.z end
local function scale(a,n)return{x=a.x*n,y=a.y*n,z=a.z*n}end
local function plus(a,b)return{x=a.x+b.x,y=a.y+b.y,z=a.z+b.z}end
local function unit(v)if not vector(v) then return nil end local n=math.sqrt(dot(v,v));if n<.000001 then return nil end return scale(v,1/n)end
local function up_for(f)return unit({x=-f.x*f.z,y=-f.y*f.z,z=1-f.z*f.z})end
-- On the supported tools build, measured GetHeadDir stops at -68/+80
-- degrees, even with PlayerSetViewAngles requesting +/-89.8. SetViewCamera
-- accepts a steeper basis. Preserve native sensitivity near the horizon
-- and smoothly extend just the outer range. Keep a tiny horizontal vector
-- for yaw while looking at the ground directly beneath the player.
local LOOK_START,LOOK_END=math.rad(30),math.rad(89.95)
local LOOK_DOWN,LOOK_UP=math.rad(68),math.rad(80)
local function play_direction(p,raw)
 local f=unit(raw)
 if not f or not p.flight or not p.allow_perspective or math.abs(f.z)<=.5 then return f,false end
 local h=math.sqrt(f.x*f.x+f.y*f.y)
 if h<.000001 then return nil,false end
 local limit=f.z<0 and LOOK_DOWN or LOOK_UP
 local pitch=math.min(limit,math.atan2(math.abs(f.z),h))
 local t=math.max(0,(pitch-LOOK_START)/(limit-LOOK_START))
 pitch=pitch+(LOOK_END-limit)*t*t*(2-t)
 local r=math.cos(pitch)/h
 return {x=f.x*r,y=f.y*r,z=(f.z<0 and -1 or 1)*math.sin(pitch)},true
end
local function horizontal_basis(direction)
 if not vector(direction) then return nil end
 local forward=unit({x=direction.x,y=direction.y,z=0});if not forward then return nil end
 return forward,{x=forward.y,y=-forward.x,z=0}
end
-- Live run 33f9667359a04903968ddb5f69a64d06: GetHeadPos stayed frozen
-- while observed native feet moved 0.68m under SetViewCamera. GetHeadDir still
-- supplies independent mouse look. Preserve the bounded local eye offset
-- observed at Begin, rotated by live yaw and translated by actual native feet;
-- never use a guest-requested position or the overridden camera as the eye.
local function posed_eye(p)return p and p.eye_height and (p.standing_eye or math.abs(p.eye_height-1.62)>.0001) end
local function same_eye(a,b)return math.abs((a or 1.62)-(b or 1.62))<=.0001 end
local function camera_eye(s,p)
 local override=p and (p.walk_eye or p.camera_owned or p.requested_mode~=0 or p.extended_look)
 -- A steep pitch can already own the camera before the first guest pose.
 -- A low calibration only affects that override; it cannot acquire one.
 if p and p.allow_perspective and (posed_eye(p) or override and p.low_calibration and p.eye_height) then
  return vector(s.position) and plus(s.position,{x=0,y=0,z=p.eye_height}) or nil
 end
 if not override or not p.allow_perspective then return copy(s.head_position) end
 local forward,right=horizontal_basis(s.head_direction);local offset=p.walk_eye or p.head_offset
 if not forward or not vector(offset) or not vector(s.position) then return nil end
 local eye=plus(s.position,plus(scale(right,offset.x),plus(scale(forward,offset.y),{x=0,y=0,z=offset.z})))
 return distance(eye,s.position)<=3 and eye or nil
end
local function quote(v) return '"'..tostring(v):gsub('[%z\1-\31\\"]',function(c)return string.format('\\u%04x',string.byte(c))end)..'"' end
local function number(v) return finite(v) and string.format('%.17g',v) or 'null' end
local function vec(v) return vector(v) and ('{"x":'..number(v.x)..',"y":'..number(v.y)..',"z":'..number(v.z)..'}') or 'null' end
local function lookup(o,k) return o[k] end
local function field(o,k) if type(o)~='table' and type(o)~='userdata' then return nil end local ok,v=pcall(lookup,o,k);return ok and v or nil end
local function read(o,k,global) local f=field(o,k);if type(f)~='function' then return nil,false end local ok,v;if global then ok,v=pcall(f) else ok,v=pcall(f,o) end return v,ok end
local function clock() local v,ok=read(System,'GetCurrTime',true);return ok and finite(v) and v>=0 and v<1000000000000 and v or nil end
local function handle(v) return type(v)=='userdata' or (finite(v) and v>0 and v==math.floor(v)) end
local function flag_clear(o,k)
 local v,ok=read(o,k)
 return ok and v==false
end
local function snapshot(no_view)
 local e=type(player)=='table' and player or nil
 local s={entity=e,id=field(e,'id')};s.position=read(e,'GetWorldPos');s.velocity=read(e,'GetVelocity')
 if not no_view then
  s.forward=read(System,'GetViewCameraDir',true);s.up=read(System,'GetViewCameraUpDir',true);s.camera=read(System,'GetViewCameraPos',true);s.fov=read(System,'GetViewCameraFov',true)
  s.head_position=read(field(e,'actor'),'GetHeadPos');s.head_direction=read(field(e,'actor'),'GetHeadDir')
 end
 s.link,s.link_ok=read(field(e,'actor'),'GetLinkedEntity')
 -- Keep all five reads, including on an unsafe frame. A missing binding,
 -- an exception or a non-boolean result must still fail closed.
 local alive=flag_clear(field(e,'actor'),'IsDead')
 local conscious=flag_clear(field(e,'actor'),'IsUnconscious')
 local standing=flag_clear(field(e,'player'),'IsSitting')
 local upright=flag_clear(field(e,'player'),'IsLaying')
 local unmounted=flag_clear(field(e,'human'),'IsMounted')
 s.flags_clear=alive and conscious and standing and upright and unmounted
 return s
end
local function normal(s,p)
 if not vector(s.forward) or not vector(s.up) or not vector(s.camera) or not finite(s.fov) or s.fov<=0 or s.fov>=math.pi then return false end
 if p and p.camera_owned then
  local eye=camera_eye(s,p);if distance(eye,s.position)>3 or distance(s.camera,eye)>4 then return false end
 elseif distance(s.camera,s.position)>3 then return false end
 local f,u=s.forward,s.up
 return math.abs(f.x*f.x+f.y*f.y+f.z*f.z-1)<=0.05 and math.abs(u.x*u.x+u.y*u.y+u.z*u.z-1)<=0.05 and math.abs(f.x*u.x+f.y*u.y+f.z*u.z)<=0.05
end
-- A distant saved position can move the native feet and first-person camera
-- one callback before GetHeadPos follows (run 8f93688573494cf1bcd02fea3f8afc2d).
-- Bridge that old readback only after a verified first write, command
-- arrival or respawn. Use System's actual view and retire on convergence.
local function settle_resume_head(s,p)
 local r=p and p.resume_head
 if not r then return end
 if p.camera_owned or p.requested_mode~=0 or posed_eye(p) or distance(s.head_position,s.position)<=3 then
  p.resume_head=nil;return
 end
 local now=clock()
 if now and now>=r.at and now-r.at<=.25 and distance(s.head_position,r.before)<=.35
  and distance(s.camera,plus(s.position,r.offset))<=.35 then
  s.head_position=copy(s.camera)
 end
end
-- Live fall 44cfb5abb77b48b79ab419231a4cd967: the native camera tracked
-- feet accurately while the head was between two earlier camera samples.
-- A frozen or detached head cannot acquire a new lease from later writes.
local function remember_drop(p,s,t)
 local path=p.drop_path or {}
 while #path>0 and (t-path[1].at>.25 or #path>=36) do table.remove(path,1) end
 path[#path+1]={at=t,eye=copy(s.camera)}
 p.drop_path=path
end
local function settle_drop(s,p)
 local path=p and p.drop_path
 if not path then return end
 local t=clock()
 if not t or t<path[#path].at or t-path[#path].at>.25 or p.camera_owned or
  p.requested_mode~=0 or posed_eye(p) or p.lifecycle then p.drop_path=nil;return end
 if distance(s.head_position,s.position)<=3 or not vector(s.head_position) then return end
 -- The actual first-person camera must still have the calibrated eye
 -- offset from the native feet. Never trust the guest position as a view.
 local f,r=horizontal_basis(s.head_direction);local o=p.head_offset
 if not f or not o or distance(s.camera,plus(s.position,plus(scale(r,o.x),plus(scale(f,o.y),{x=0,y=0,z=o.z}))))>.35 then return end
 local b=s.camera;local h=s.head_position
 for i=#path,1,-1 do
  if t-path[i].at>.25 then break end
  local a=path[i].eye
  if a.z>b.z then
   local q=math.max(0,math.min(1,(h.z-b.z)/(a.z-b.z)))
   if distance(h,{x=b.x+(a.x-b.x)*q,y=b.y+(a.y-b.y)*q,z=b.z+(a.z-b.z)*q})<=.35 then
    s.head_position=copy(s.camera);p.descent_corrections=(p.descent_corrections or 0)+1
    return
   end
  end
  b=a
 end
end
local function safe(s,p,no_view)
 if not s.entity or s.entity~=player or s.id==nil or field(s.entity,'id')~=s.id or not vector(s.position) or not vector(s.velocity) then return 'player_unavailable' end
 if type(s.id)~='userdata' and not(finite(s.id) and s.id>0 and s.id==math.floor(s.id)) then return 'identity_unavailable' end
 if not s.flags_clear then return 'unsafe_player_state' end
 if not s.link_ok or (s.link~=nil and s.link~=0) then return 'linked_player' end
 if p and (s.entity~=p.entity or s.id~=p.id or (s.link==nil)~=p.link_nil) then return 'player_changed' end
 if p and distance(s.position,p.last_owned)>.35 then return 'unexpected_player_navigation' end
 if no_view then
  -- KCD owns the animation, camera and body. A brief root-motion velocity
  -- is harmless here; never follow it or move the original drift envelope.
  if distance(s.position,p.latest.target)>.35 then return 'unexpected_player_navigation' end
  if dot(s.velocity,s.velocity)>6*6 then return 'native_input_or_velocity' end
  return nil
 end
 if not normal(s,p) then return 'camera_unavailable' end
 settle_resume_head(s,p)
 settle_drop(s,p)
 if p and p.allow_perspective and (distance(camera_eye(s,p),s.position)>3 or not unit(s.head_direction) or not up_for(unit(s.head_direction))) then return 'head_camera_unavailable' end
 local c=p and p.body_contact
 local moving=s.velocity.x*s.velocity.x+s.velocity.y*s.velocity.y>.2*.2 or math.abs(s.velocity.z)>6
 if c then
  if moving then c.quiet=nil
  else
   -- A wide, recumbent body can enclose the entire turnaround. A
   -- separate crossing requires sustained quiet AND confirmed travel.
   local at=clock()
   c.quiet=c.quiet or at
   -- A stationary brush can end without a single guest step. Only
   -- another independently observed approach may start it again.
   if at and (at-c.quiet>=.15 and distance(p.last_owned,c.last)>.4 or
              c.still and at-c.quiet>=.6) then p.body_contact=nil end
  end
 end
 if moving then
  local ok,allowed,diagnostic=false,false,nil
  if p and type(MineCome.GameplayCombatIncomingAllowsReaction)=='function'then ok,allowed,diagnostic=pcall(MineCome.GameplayCombatIncomingAllowsReaction,p.run,p,s.entity,s.id,s.velocity,s.position)end
  if math.abs(s.velocity.z)>6 or not ok or allowed~=true then
   if p then local at=clock();p.rejected_motion={at=at,velocity=copy(s.velocity),position=copy(s.position),last_owned=copy(p.last_owned),target=p.latest and copy(p.latest.target),source_age_ms=at and p.latest and (at-p.latest.received)*1000 or nil,reaction=type(diagnostic)=='table' and diagnostic or{reason=ok and 'unavailable' or 'guard_failed'}}end
   return 'native_input_or_velocity'
  end
 end
 return nil
end
local function inside(p,v,margin) local b=p.bounds;return vector(v) and v.x>=b[1]-margin and v.x<=b[2]+margin and v.y>=b[3]-margin and v.y<=b[4]+margin and v.z>=b[5]-margin and v.z<=b[6]+margin end
-- Same inspected sources as terrain_session.lua and probes/aim_probe.lua:
-- kcd2-mod-docs 9cb0675 script_bind_2025_01_14, CScriptBindPhysics__
-- RayWorldIntersection@IFunctionHandler__.html:107 and installed Data/Scripts.pak
-- Cloth.lua:82 (ent_static), PressurizedObject.lua:308-310 (range, skip ID, hits).
local function wall_contact(hits,count,nearest,direction)
 if not nearest or nearest<.10 or nearest>4.5 then return end
 local contact
 for i=1,count do
  local h=hits[i]
  -- The native array need not be sorted. A second contact within the
  -- position tolerance could be a different face, actor or obstruction.
  if h.dist<=nearest+.01 then
   if h.dist~=nearest or contact or h.entity~=nil then return end
   local n=copy(h.normal)
   if not n or math.abs(dot(n,n)-1)>.0001 or math.abs(n.z)>.20 or
    math.max(math.abs(n.x),math.abs(n.y))<.94 or dot(direction,n)>-.15 then return end
   contact={pos=copy(h.pos),normal=n}
  end
 end
 return contact
end
local function aim_sample(p,s)
 local unknown={known=false,distance=-1,terrain_hit=false};local began=clock()
 local trace=field(Physics,'RayWorldIntersection')
 if not began or type(trace)~='function' then return unknown end
 -- The camera guard permits small length error; ray distances are metres, so
 -- publish and intersect the same exactly normalized direction.
 local origin=s.eye or s.camera;local direction=unit(s.aim_direction or s.forward)
 if not direction then return unknown end
 if not s.aim_direction then s.forward=direction end
 local all_mask,terrain_mask,static_mask=ent_all,ent_terrain,ent_static
 local function read_ray(mask)
  if not finite(mask) or mask<=0 or mask>2147483647 or mask~=math.floor(mask) then return nil end
  local hits={};local d=scale(direction,4.5)
  local count=trace(copy(origin),d,16,mask,s.id,nil,hits)
  if not finite(count) or count<0 or count>=16 or count~=math.floor(count) then return nil end
  local nearest=-1
  for i=1,16 do local h=hits[i]
   if i>count then if h~=nil then return nil end
   else
    if type(h)~='table' or not vector(h.pos) or not finite(h.dist) or h.dist<0 or h.dist>4.5 then return nil end
    local expected=plus(origin,scale(direction,h.dist))
    if distance(h.pos,expected)>.01 then return nil end
    if nearest<0 or h.dist<nearest then nearest=h.dist end
   end
  end
  if hits[17]~=nil then return nil end
  -- Keep ordinary distance and terrain classification independent of
  -- stricter wall evidence. Never trust a sparse or extended hit array.
  for key in pairs(hits)do
   if not finite(key) or key<1 or key>count or key~=math.floor(key) then return nearest end
  end
  return nearest,hits,count
 end
 local function ray(mask)
  local ok,nearest,hits,count=pcall(read_ray,mask)
  if ok then return nearest,hits,count end
 end
 local all,hits,count=ray(all_mask)
 local terrain,ground=ray(terrain_mask);local ended=clock()
 if all==nil or terrain==nil or not ended or ended<began or ended-began>.25 or s.entity~=player or field(s.entity,'id')~=s.id then return unknown end
 if terrain>=0 and (all<0 or terrain<all-.03) then return unknown end
 local aim={known=true,distance=all,terrain_hit=terrain>=0 and math.abs(terrain-all)<=.03}
 if aim.terrain_hit or (terrain>=0 and terrain<=all+.03) or all<.10 or not hits or not ground or not finite(static_mask) or
  static_mask<1 or static_mask>=all_mask or static_mask~=math.floor(static_mask) or math.floor(terrain_mask/static_mask)%2~=0 or
  math.floor(all_mask/static_mask)%2~=1 then return aim end
 local bit=static_mask;while bit%2==0 do bit=bit/2 end
 if bit~=1 then return aim end
 local function owned()
  return state.active==p and not p.stopping and p.entity==s.entity and p.id==s.id and
   player==s.entity and field(player,'id')==s.id and ent_all==all_mask and ent_terrain==terrain_mask and
   ent_static==static_mask and field(Physics,'RayWorldIntersection')==trace
 end
 local function verified_wall()
  local first=wall_contact(hits,count,all,direction)
  if not first or not owned() or began<p.last_clock or ended>=p.deadline then return end
  local d,scenery,n=ray(static_mask)
  if not scenery or math.abs(d-all)>.01 then return end
  local second=wall_contact(scenery,n,d,direction)
  if not second or distance(first.pos,second.pos)>.01 or distance(first.normal,second.normal)>.01 then return end
  local t=clock()
  if t and t>=ended and t-began<=.25 and t<p.deadline and owned() then return first.normal end
 end
 local ok,n=pcall(verified_wall)
 if ok then aim.wall_normal=n end
 return aim
end
local function emit(p,event,result,s,seq)
 if not System or type(System.LogAlways)~='function' then return false end
 local t='{"schema":1,"run":'..quote(p.run)..',"event":'..quote(event)..',"result":'..quote(result)..',"seq":'..number(seq or 0)
  ..',"active":'..tostring(not p.terminal)..',"pose_seq":'..number(p.sequence or 0)..',"applied_seq":'..number(p.applied or 0)..',"writes":'..number(p.writes or 0)
  ..',"sampled_engine_seconds":'..number(clock())..',"player":'..vec(s and s.position)..',"camera":'..vec(s and s.camera)..',"forward":'..vec(s and s.forward)..',"up":'..vec(s and s.up)..',"fov":'..number(s and s.fov)
  ..(p.allow_perspective and (',"perspective":'..number(s and s.perspective)..',"eye":'..vec(s and s.eye)..',"aim_direction":'..vec(s and s.aim_direction)..',"camera_forward":'..vec(s and s.camera_forward)..',"camera_up":'..vec(s and s.camera_up)) or '')
  ..(s and s.aim and (',"aim":{"known":'..tostring(s.aim.known)..',"distance":'..number(s.aim.distance)..',"terrain_hit":'..tostring(s.aim.terrain_hit)..',"range":4.5'
   ..(s.aim.wall_normal and (',"wall_normal":'..vec(s.aim.wall_normal)) or '')..'}') or '')
  ..',"camera_basis_valid":'..tostring(s~=nil and normal(s,p))..',"camera_override_changed":'..tostring(p.camera_attempted==true)..',"camera_restored":'..tostring(p.camera_restored==true)..',"camera_reset_attempts":'..number(p.reset_attempts or 0)..',"timers_cancelled":'..tostring(p.timers_cancelled==true)..',"position_restored":false,"control_state_changed":false}'
 if p.allow_perspective then t=t:sub(1,-2)..',"body_visible_baseline_owned":true,"body_hidden":'..tostring(p.body_hidden==true)..',"body_restore_dispatched":'..tostring(p.body_restore_dispatched==true)..',"body_draw_calls":'..number(p.body_draw_calls or 0)..'}' end
 if p.allow_perspective then local g=p.camera_geometry;t=t:sub(1,-2)..',"camera_collision_generation":'..number(g and g.generation or 0)..',"camera_collision_required":'..number(p.latest and p.latest.camera_generation or 0)..',"camera_collision_complete":'..tostring(g~=nil and g.complete==true)..',"camera_collision_boxes":'..number(g and #g.boxes or 0)..',"camera_collision_distance":'..number(p.camera_owned_distance or 0)..'}' end
 if event=='terminal' and p.allow_perspective then
  if p.contact_ticks then t=t:sub(1,-2)..',"floor_contact_checks":'..number(p.contact_ticks)..'}' end
  t=t:sub(1,-2)..',"deferred_step_views":'..number(p.deferred_steps or 0)..',"same_tick_step_views":'..number(p.same_tick_steps or 0)
   ..',"solo_start_writes":'..number(p.solo_writes or 0)..',"paired_start_writes":'..number(p.paired_writes or 0)..',"paired_start_views":'..number(p.paired_views or 0)..'}'
  local r=p.resume_head
  if result=='head_camera_unavailable' then
   local path=p.drop_path or {};local newest=path[#path];local oldest=path[1];local latest=p.latest or {}
   t=t:sub(1,-2)..',"descent_samples":'..number(#path)..',"descent_start":'..vec(oldest and oldest.eye)..',"descent_end":'..vec(newest and newest.eye)..',"descent_at":'..number(newest and newest.at)..',"falling":'..tostring(latest.falling==true)..',"landing":'..tostring(p.segment and p.segment.descend==true or false)..',"last_write":'..vec(p.last_owned)..',"head_offset":'..vec(p.head_offset)..'}'
  end
  t=t:sub(1,-2)..',"head_position":'..vec(s.head_position)..',"head_direction":'..vec(s.head_direction)..',"prior_head":'..vec(r and r.before)..',"descent_corrections":'..number(p.descent_corrections or 0)..',"batched_steps":'..number(p.batched_steps or 0)..'}'
 end
 if event=='lifecycle' and p.lifecycle then local life=p.lifecycle;t=t:sub(1,-2)..',"lifecycle":'..quote(life.phase)..',"respawn_epoch":'..number(life.epoch)..',"from":'..vec(life.from)..',"target":'..vec(life.target)..'}' end
 if event=='terminal' and result=='native_input_or_velocity' and p.rejected_motion then local d=p.rejected_motion;local r=d.reaction
  t=t:sub(1,-2)..',"rejected_motion":{"sampled_engine_seconds":'..number(d.at)..',"velocity":'..vec(d.velocity)..',"position":'..vec(d.position)..',"last_owned":'..vec(d.last_owned)..',"guest_target":'..vec(d.target)..',"source_age_ms":'..number(d.source_age_ms)..',"reaction_reason":'..quote(r.reason)..',"injury_age_ms":'..number(r.injury_age_ms)..',"guest_hurt_ack":'..number(r.guest_hurt_ack)..',"guest_hurt_age_ms":'..number(r.guest_hurt_age_ms)..',"native_health":'..number(r.native_health)..',"native_maximum":'..number(r.native_maximum)..'}}'
 end
 -- KCD2 1.5.5 script_bind.zip, CScriptBindAction__SaveXML. The binding
 -- takes definition file, output file and a data table in that order.
 -- https://www.cryengine.com/docs/static/engines/cryengine-3/categories/1638401/pages/1933313
 -- Only a confirmed write replaces the matching camera log record. If
 -- unavailable, fall through with the exact same sample, including its time.
 if event=='view' and p.view_channel then
  local save=field(CryAction,'SaveXML')
  if type(save)=='function' then
   local ok,written=pcall(save,p.view_channel..'/camera-layout.xml',p.view_channel..'/camera-reply.xml',{sample=t})
   if ok and written==true then return true end
  end
  p.view_channel=false
 end
 local ok,v=pcall(System.LogAlways,'[MineComeGameplayMovement] '..t)
 if ok and v~=false and event=='view' then
  -- A deferred camera readback can emit after the console request's marker.
  -- KCD's log reader otherwise sees this receipt only when a later log call
  -- delimits the tail. Emit that delimiter here on the same game callback;
  -- never resample the camera or change its identity/timestamp to flush it.
  -- The host retains its bounded fallback if this best-effort marker fails.
  pcall(System.LogAlways,'[MineComeGameplayViewFlush] '..p.run)
 end
 return ok and v~=false
end
local function cancel(p)
 local good=true
 local kill=field(Script,'KillTimer')
 for slot,id in pairs(p.timers) do p.timers[slot]=nil;local ok,v=false,false;if type(kill)=='function' then ok,v=pcall(kill,id) end;if not ok or v==false then good=false end end
 p.timers_cancelled=good;return good
end
local function body_valid(p)
 if player~=p.entity or field(player,'id')~=p.id or field(p.entity,'DrawSlot')~=p.draw_body then return false end
 local ok,valid=pcall(p.slot_valid,p.entity,0);local good,character=pcall(p.slot_character,p.entity,0);local visible,hidden=pcall(p.is_hidden,p.entity)
 return ok and valid==true and good and character==true and visible and hidden==false
end
local function draw_body(p,enabled)
 if not body_valid(p) then return false end
 p.body_draw_calls=(p.body_draw_calls or 0)+1;p.body_restore_needed=true;p.body_restore_dispatched=false
 local ok,v=pcall(p.draw_body,p.entity,0,enabled)
 if ok and v~=false then p.body_hidden=enabled==0;p.body_restore_needed=enabled==0;p.body_restore_dispatched=enabled==1;return true end
 return false
end
local function restore_body(p)return not p.body_restore_needed or draw_body(p,1)end
local function suppress_body(p,t)
 if not draw_body(p,0) then return false end
 p.body_mode=p.requested_mode;p.body_refresh_at=t+1
 return true
end
local arm,finish,cleanup
local function terminal(p,reason)
 if state.active~=p or p.terminal then return false end
 p.terminal=true;cancel(p);state.active=nil;state.last=p
 -- Stop in place on both explicit stop and failure; never restore an old origin.
 return emit(p,'terminal',reason,snapshot(p.dialogue))
end
finish=function(p,reason)
 if state.active~=p or p.terminal then return false end
 if p.stopping then return true end
 p.spin=nil
 if not p.camera_owned and not p.body_restore_needed then return terminal(p,reason) end
 p.stopping=true;p.stop_reason=reason;p.cleanup_started=clock();p.cleanup_attempts=0;cancel(p)
 return cleanup(p)
end
arm=function(p,slot,name,delay)
 if p.timers[slot]~=nil then return false end
 local data={owner=p,slot=slot};p.data[slot]=data
 local ok,id=pcall(Script.SetTimerForFunction,delay,name,data,true)
 if not ok or not handle(id) then return false end p.timers[slot]=id;return true
end
local function consume(data)
 if type(data)~='table' then return nil end local p=data.owner
 if type(p)~='table' or state.active~=p or p.terminal or p.data[data.slot]~=data or not handle(p.timers[data.slot]) then return nil end
 p.timers[data.slot]=nil;return p
end
local function restored(s,p)
 return s.entity==p.entity and s.id==p.id and normal(s) and distance(s.head_position,s.position)<=3
  and distance(s.camera,s.head_position)<=.05 and distance(unit(s.forward),unit(s.head_direction))<=.02
end
cleanup=function(p)
 local s=snapshot()
 local camera_ok=not p.camera_owned or p.cleanup_attempts>0 and p.cleanup_reset_succeeded and restored(s,p)
 if camera_ok and p.camera_owned then p.camera_owned=false;p.camera_restored=true end
 local body_ok=not p.body_restore_needed or p.cleanup_attempts<3 and restore_body(p)
 if camera_ok and body_ok then return terminal(p,p.stop_reason) end
 if p.cleanup_attempts>=3 then return terminal(p,(camera_ok and 'body_restore_failed:' or 'camera_restore_failed:')..p.stop_reason) end
 p.cleanup_attempts=p.cleanup_attempts+1
 if not camera_ok then p.reset_attempts=(p.reset_attempts or 0)+1;local ok,v=pcall(p.reset_camera);p.cleanup_reset_succeeded=ok and v~=false end
 -- Reset bindings can apply on the next engine frame. Three bounded retries
 -- retain ownership until a current head/camera readback confirms release.
 if not arm(p,'cleanup','MineCome_GameplayMovementCleanup',50) then
  while p.cleanup_attempts<3 do p.cleanup_attempts=p.cleanup_attempts+1;if p.camera_owned then p.reset_attempts=(p.reset_attempts or 0)+1;pcall(p.reset_camera) end;restore_body(p) end
  -- A failed slot restore in native first person owns no camera. Do not
  -- acquire one (or claim a reset) just because the retry timer failed.
  if p.camera_owned then
   s=snapshot();p.camera_restored=restored(s,p);p.camera_owned=not p.camera_restored
  end
  return terminal(p,not p.camera_owned and not p.body_restore_needed and p.stop_reason or 'camera_or_body_restore_unverified:'..p.stop_reason)
 end
 return true
end
function MineCome_GameplayMovementCleanup(data)local p=consume(data);if p and p.stopping then return cleanup(p) end return false end
local function clipped_distance(s,eye,direction,up)
 if not Physics or type(Physics.RayWorldIntersection)~='function' or not finite(ent_all) or ent_all<=0 or ent_all>2147483647 or ent_all~=math.floor(ent_all) then return 0 end
 local right=unit({x=direction.y*up.z-direction.z*up.y,y=direction.z*up.x-direction.x*up.z,z=direction.x*up.y-direction.y*up.x})
 if not right then return 0 end
 local nearest=2.5
 for _,corner in ipairs({{0,0},{-.12,-.12},{-.12,.12},{.12,-.12},{.12,.12}}) do
  local origin=plus(eye,plus(scale(right,corner[1]),scale(up,corner[2])));local hits={}
  local ok,count=pcall(Physics.RayWorldIntersection,copy(origin),scale(direction,2.5),16,ent_all,s.id,nil,hits)
  if not ok or not finite(count) or count<0 or count>=16 or count~=math.floor(count) then return 0 end
  for i=1,16 do local h=hits[i]
   if i>count then if h~=nil then return 0 end
   else
    if type(h)~='table' or not vector(h.pos) or not finite(h.dist) or h.dist<0 or h.dist>2.5 or distance(h.pos,plus(origin,scale(direction,h.dist)))>.01 then return 0 end
    nearest=math.min(nearest,math.max(0,h.dist-.15))
   end
  end
  if hits[17]~=nil then return 0 end
 end
 return nearest
end
-- Immutable, guest-owned VISUAL voxel boxes. Sweep the camera volume, rather
-- than its centre alone, so its near plane cannot cross a thin slab/fence face.
local function owned_camera_distance(p,origin,direction,reach)
 local required=p.latest and p.latest.camera_generation
 local geometry=p.camera_geometry
 if not required or not geometry or geometry.generation~=required or not geometry.complete then return 0 end
 local nearest=reach or 2.5
 local radius=reach and 0 or .12
 for _,b in ipairs(geometry.boxes) do
  -- Geometry arrives before its pose. Bind locality only once that same
  -- generation is requested, including after a distant respawn.
  if geometry.explore then
   local t=p.latest.target
   if b[1]<t.x-32.01 or b[4]>t.x+32.01 or b[2]<t.y-32.01 or b[5]>t.y+32.01 then return 0 end
  end
  local entry,leave=0,nearest
  for axis,key in ipairs({'x','y','z'}) do
   local minimum,maximum=b[axis]-radius,b[axis+3]+radius
   local at,speed=origin[key],direction[key]
   if math.abs(speed)<.0000001 then
    if at<minimum or at>maximum then entry=math.huge;break end
   else
    local a,c=(minimum-at)/speed,(maximum-at)/speed
    if a>c then a,c=c,a end
    entry=math.max(entry,a);leave=math.min(leave,c)
    if entry>leave then break end
   end
  end
  if entry<=leave then nearest=math.min(nearest,math.max(0,entry-(reach and .001 or .03))) end
 end
 return nearest
end
-- Dialogue uses the eye ray through the same complete, generation-bound
-- Minecraft shapes as third person. No near-plane padding for the crosshair.
function MineCome.GameplayMovementDialogueReach(run,origin,direction,reach)
 local p=state.active
 if not p or p.run~=run or p.stopping or not p.allow_perspective or p.requested_mode~=0 or
    not vector(origin) or not vector(direction) or not finite(reach) or reach<=0 or reach>4.5 then return 0 end
 local d=unit(direction);if not d then return 0 end
 return owned_camera_distance(p,origin,d,reach)
end
-- Explore bounds are symmetric about the captured anchor in X/Y. The host
-- verifies the canonical origin exactly. Allow float conversion at the native
-- boundary, preserving the integer grid for decoded endpoints.
local function camera_offset(delta)
 local snapped=math.floor(delta/1024+.5)*1024
 if math.abs(snapped)<=8192 and math.abs(delta-snapped)<.01 then return snapped end
end
-- Chunks never become visible individually. Poses bind a complete generation;
-- a missing/incomplete/new generation collapses to the eye until committed.
function MineCome.GameplayCameraGeometry(run,generation,index,total,ox,oy,oz,complete,packed)
 local p=state.active
 if not token(run) or not p or p.run~=run or not p.allow_perspective then return false,'inactive' end
 if p.stopping then return false,'stopping' end
 if not finite(generation) or generation<1 or generation>10000000 or generation~=math.floor(generation)
  or not finite(index) or not finite(total) or index~=math.floor(index) or total~=math.floor(total) or total<1 or total>16 or index<1 or index>total
  or not vector({x=ox,y=oy,z=oz}) or type(complete)~='boolean' or type(packed)~='string' or #packed>768 or #packed%24~=0 or packed:find('[^0-9a-f]')
  or (not complete and (total~=1 or #packed~=0)) or (#packed==0 and (index~=1 or total~=1)) then return false,'camera_geometry_invalid' end
 local bounds=p.bounds
 local explore=bounds[2]-bounds[1]>4096 or bounds[4]-bounds[3]>4096
 local dx,dz
 if explore then
  dx=camera_offset(ox-(bounds[1]+bounds[2])*.5)
  dz=camera_offset((bounds[3]+bounds[4])*.5-oy)
  if not dx or not dz or math.abs(oz-(bounds[5]+57))>=.01 or (#packed==0 and (dx~=0 or dz~=0)) then return false,'camera_geometry_origin' end
 end
 local committed=p.camera_geometry
 if committed and generation<=committed.generation then return false,'camera_geometry_replayed' end
 local stage=p.camera_geometry_pending
 if index==1 then
  if stage and generation<=stage.generation then return false,'camera_geometry_replayed' end
  stage={generation=generation,total=total,origin={x=ox,y=oy,z=oz},complete=complete,boxes={},next=1,explore=explore};p.camera_geometry_pending=stage
 end
 if not stage or stage.generation~=generation or stage.next~=index or stage.total~=total or stage.complete~=complete
  or distance(stage.origin,{x=ox,y=oy,z=oz})~=0 then return false,'camera_geometry_sequence' end
 local boxes={}
 for offset=1,#packed,24 do
  local q={};for i=1,6 do local n=tonumber(packed:sub(offset+(i-1)*4,offset+i*4-1),16);if n>=32768 then n=n-65536 end;q[i]=n/16 end
  for i=1,3 do if q[i]>=q[i+3] or q[i+3]-q[i]>2 then return false,'camera_geometry_box_invalid' end end
  if explore and (q[1]+dx< -8196 or q[4]+dx>8196 or q[3]+dz< -8196 or q[6]+dz>8196 or
      q[2]< -56 or q[5]>316) then return false,'camera_geometry_box_invalid' end
  boxes[#boxes+1]={ox+q[1],oy-q[6],oz+q[2],ox+q[4],oy-q[3],oz+q[5]}
 end
 if #stage.boxes+#boxes>512 then return false,'camera_geometry_capacity' end
 for _,b in ipairs(boxes) do stage.boxes[#stage.boxes+1]=b end
 stage.next=index+1
 if index==total then p.camera_geometry=stage;p.camera_geometry_pending=nil end
 return true,index==total and 'committed' or 'staged'
end
-- Native head height settled at 1.14 m in 6624da59 and at 1.397 m
-- on the uphill landing in 270a360f. Allow 20 cm of ordinary head
-- movement around the 1.62 m standing eye. A larger drop needs the
-- unowned camera and head to agree at rest over multiple readings.
-- Keep the corrected eye until cleanup. GetHeadPos can freeze while
-- the camera is owned, so it cannot tell us when to switch back.
local MIN_STANDING_HEAD=1.62-.20
local function low_native_head(s,p)
 local h,v=s.head_position,s.position
 return vector(h) and h.z-v.z>=1 and h.z-v.z<MIN_STANDING_HEAD and (h.x-v.x)^2+(h.y-v.y)^2<=.25^2
  and math.abs(s.velocity.z)<=.2 and restored(s,p)
end
local function check_standing_eye(p,s,t)
 if p.standing_eye or not p.flight or not p.allow_perspective then return end
 local a,v=p.latest,s.position
 if p.camera_owned or p.requested_mode~=0 or not p.eye_height or not same_eye(p.eye_height,1.62)
    or not a or not a.stationary or a.gliding or a.falling or a.riptide or p.last_mount or p.lifecycle
    or p.resume_head or p.drop_path or not low_native_head(s,p) or distance(v,a.target)>.01 then
  p.low_head=nil;return
 end
 local witness=p.low_head
 if not witness or t-witness.at>.2 or distance(v,witness.feet)>.01 then
  p.low_head={at=t,feet=copy(v)}
 elseif t-witness.at>=.05 then
  p.standing_eye=true;p.low_head=nil
 end
end
-- A mode is acknowledged only from System's actual camera readback. The eye
-- and natural look belong to that exact submitted view, never a later head pose.
local function admit_view(p,s,read_only)
 if not p.allow_perspective then return s end
 if not p.camera_owned then
  if posed_eye(p) or p.low_head then return nil end
  s.perspective=0;s.eye=copy(s.camera);s.forward=unit(s.forward);s.aim_direction=copy(s.forward);s.camera_forward=copy(s.forward);s.camera_up=copy(s.up);return s
 end
 if p.camera_releasing then return nil end
 local r;local now=clock();local actual=unit(s.forward)
 if not now or not actual then return nil end
 -- System can expose a view two or more callbacks behind the most recent
 -- SetViewCamera. Match the actual view against bounded immutable requests;
 -- never combine its camera with the newest (different) head/eye/mode.
 -- A first stride can be shorter than 3 cm. Require the actual engine
 -- readback at the submitted eye, including sub-centimetre progress.
 local history=p.camera_requests or {}
 for i=#history,1,-1 do local candidate=history[i]
  if not (p.low_calibration and p.eye_height and not candidate.eye_height) and same_eye(candidate.eye_height,p.eye_height)
   and now>=candidate.at and now-candidate.at<=.25 and distance(s.camera,candidate.camera)<=(candidate.walk and .0005 or .03) and distance(actual,candidate.direction)<=.01
   and (math.abs(actual.z)<.99 or distance(s.up,candidate.up)<=.02) then r=candidate;break end
 end
 if not r then return nil end
 s.camera_forward=unit(s.forward);s.camera_up=copy(s.up);s.eye=copy(r.eye);s.aim_direction=copy(s.camera_forward);s.perspective=r.mode
 s.forward=copy(r.forward);s.up=copy(r.up)
 if not read_only then p.unacked_since=nil end
 return s
end
local function sample_view(p,s,request)
 local admitted=admit_view(p,s);if not admitted then return false end
 if request.with_aim then admitted.aim=aim_sample(p,admitted) end
 return emit(p,'view','sampled',admitted,request.seq)
end
local function release_camera(p,t)
 local s=p.camera_releasing and snapshot()
 if p.camera_releasing and restored(s,p) then
  -- The final submitted override may never be sampled after the eye changes.
  -- Its deadline ends with verified release, not on the next crouch or glide.
  p.camera_owned=false;p.camera_releasing=nil;p.camera_requests=nil;p.unacked_since=nil;p.camera_restored=true
  if not p.dialogue and not suppress_body(p,t) then return false,'body_hide_failed' end
  return true
 end
 if not p.camera_releasing then p.camera_releasing=t;p.release_attempts=0;p.release_at=nil end
 if t-p.camera_releasing>.25 then return false,'camera_release_failed' end
 if p.release_at and t-p.release_at<.05 then return true end
 if p.release_attempts>=3 then return true end
 p.release_attempts=p.release_attempts+1;p.reset_attempts=(p.reset_attempts or 0)+1
 p.release_at=t
 local ok,v=pcall(p.reset_camera);if not ok or v==false then return false,'camera_release_failed' end
 return true
end
local function update_camera(p,t,head)
 if not p.allow_perspective then return true end
 -- Camera ownership can end while Minecraft still owns rendering. Reassert
 -- on view/lifecycle transitions and at most once a second otherwise in
 -- case the actor renderer refreshed the slot. Never hide the entity.
 if p.body_mode~=p.requested_mode or t>=p.body_refresh_at then
  if not suppress_body(p,t) then return false,'body_hide_failed' end
 end
 local _,extend=play_direction(p,head)
 -- A small release band prevents repeated camera handoffs at the threshold.
 p.extended_look=extend or (p.extended_look and math.abs(head.z)>math.sin(math.rad(27)))
 -- The first-person walking override ends at the last verified feet.
 -- Write the final step before releasing, or the camera stalls for
 -- one frame just before the native camera catches up.
 local w,a=p.walk_eye,p.latest
 if w then
  if p.requested_mode~=0 or posed_eye(p) or p.extended_look or p.lifecycle or not a or
     a.falling or a.gliding or a.riptide or a.minecart or a.horse or a.boat or
     t-p.segment.sampled_at>SMOOTH or w.arrived==p.sequence then p.walk_eye=nil
  elseif p.applied==p.sequence then w.arrived=p.sequence end
 end
 if (p.requested_mode==0 and not p.walk_eye and not posed_eye(p) and not p.extended_look) or p.camera_releasing then
  if not p.camera_owned then return true end
  return release_camera(p,t)
 end
 -- An override needs the live eye after applying movement. Native first
 -- person never consumes this extra readback. Position writes retain their
 -- own independent verification in the tick.
 local s=snapshot()
 local forward=play_direction(p,s.head_direction);local up=forward and up_for(forward)
 local eye=camera_eye(s,p)
 if not forward or not up or not eye then return false,'head_camera_unavailable' end
 local offset=scale(forward,p.requested_mode==1 and -1 or 1)
 local owned_reach=p.requested_mode==0 and 0 or owned_camera_distance(p,eye,offset)
 local reach=p.requested_mode==0 and 0 or math.min(clipped_distance(s,eye,offset,up),owned_reach);p.camera_owned_distance=owned_reach
 local target=plus(eye,scale(offset,reach));local direction=scale(forward,p.requested_mode==2 and -1 or 1)
 local history=p.camera_requests or {};p.camera_requests=history
 while #history>0 and (t-history[1].at>.25 or #history>=16) do table.remove(history,1) end
 history[#history+1]={walk=p.walk_eye~=nil,camera=target,direction=direction,eye=copy(eye),eye_height=p.eye_height,forward=forward,up=up,mode=p.requested_mode,at=t}
 p.camera_attempted=true;p.camera_owned=true;p.camera_restored=false;p.unacked_since=p.unacked_since or t
 if t-p.unacked_since>.25 then return false,'camera_readback_expired' end
 local ok,v=pcall(p.set_camera,copy(target),{direction.x,direction.y,direction.z})
 if not ok or v==false then return false,'camera_write_failed' end
 return true
end
function MineCome.GameplayMovementBegin(run,duration_ms,minx,maxx,miny,maxy,minz,maxz,flight,allow_perspective)
 if not token(run) or not finite(duration_ms) or duration_ms<1000 or duration_ms>86400000 or duration_ms~=math.floor(duration_ms) then return false,'invalid_identity_or_duration' end
 if flight~=nil and type(flight)~='boolean' then return false,'invalid_flight_profile' end
 if allow_perspective~=nil and type(allow_perspective)~='boolean' then return false,'invalid_perspective_profile' end
 if state.active then return false,'busy' end
 -- A failed bounded cleanup retains its ownership debt in the terminal state.
 -- A new run must not adopt that overridden camera/hidden body as its baseline.
 if state.last and (state.last.camera_owned or state.last.body_restore_needed) then return false,'prior_cleanup_incomplete' end
 if MineCome._movement_probe and (MineCome._movement_probe.active or MineCome._movement_probe.follower) then return false,'diagnostic_busy' end
 if MineCome._perspective_probe and MineCome._perspective_probe.active then return false,'diagnostic_busy' end
 local bounds={minx,maxx,miny,maxy,minz,maxz};for i=1,6 do if not finite(bounds[i]) or math.abs(bounds[i])>=LIMIT then return false,'invalid_bounds' end end
 -- KCD2 Lua numbers are float32. The real 2040.651 anchor gives a
 -- one-ULP (0.001953125 m) span error when its east/west limits are added.
 -- Only the global envelope needs this tolerance. Each pose still requires
 -- validated coverage on the host before dispatch.
 for i=1,5,2 do
  local span=bounds[i+1]-bounds[i]
  if span<=0 or span>4096 and (i==5 or math.abs(span-16391.38)>.002) then return false,'invalid_bounds' end
 end
 if (maxx-minx>4096 or maxy-miny>4096) and (math.abs(maxx-minx-16391.38)>.002 or
    math.abs(maxy-miny-16391.38)>.002 or math.abs(maxz-minz-374)>.0001) then return false,'invalid_bounds' end
 local s,t=snapshot(),clock();local reason=safe(s)
 if reason then return false,reason end
 if not t or type(field(s.entity,'SetWorldPos'))~='function' or not Script or type(Script.SetTimerForFunction)~='function' or type(Script.KillTimer)~='function' then return false,'api_unavailable' end
 local p={run=run,entity=s.entity,id=s.id,link_nil=s.link==nil,created=t,deadline=t+duration_ms/1000,last_clock=t,last_owned=copy(s.position),bounds=bounds,timers={},data={},sequence=0,applied=0,writes=0,view_sequence=0}
 p.allow_perspective=allow_perspective==true;p.requested_mode=0
 if p.allow_perspective then
  p.set_camera=field(CryAction,'SetViewCamera');p.reset_camera=field(CryAction,'ResetToNormalCamera')
  if type(p.set_camera)~='function' or type(p.reset_camera)~='function' or distance(s.head_position,s.position)>3 or not unit(s.head_direction) or not up_for(unit(s.head_direction)) then return false,'perspective_api_unavailable' end
  local forward,right=horizontal_basis(s.head_direction);if not forward then return false,'perspective_api_unavailable' end
  local delta={x=s.head_position.x-s.position.x,y=s.head_position.y-s.position.y,z=s.head_position.z-s.position.z}
  p.head_offset={x=dot(delta,right),y=dot(delta,forward),z=delta.z}
  p.low_calibration=flight==true and low_native_head(s,p)
  p.draw_body,p.slot_valid,p.slot_character,p.is_hidden=field(s.entity,'DrawSlot'),field(s.entity,'IsSlotValid'),field(s.entity,'IsSlotCharacter'),field(s.entity,'IsHidden')
  if type(p.draw_body)~='function' or type(p.slot_valid)~='function' or type(p.slot_character)~='function' or type(p.is_hidden)~='function' or not body_valid(p) then return false,'body_slot_unavailable' end
 end
 -- Vanilla 1.21.1 PlayerEntity.getOffGroundSpeed doubles default .05 flight
 -- acceleration when sprinting; LivingEntity.travel damps XZ by .91. Its
 -- asymptote is below24m/s. Walking retains its existing12m/s admission.
 p.flight=flight==true;p.max_speed=p.flight and 24 or 12
 if not inside(p,s.position,2) then return false,'host_outside_capture' end
 state.active=p
 if not arm(p,'hard','MineCome_GameplayMovementExpiry',duration_ms) or not arm(p,'tick','MineCome_GameplayMovementTick',1) then finish(p,'initial_timer_failed');return false,'initial_timer_failed' end
 if p.allow_perspective and not suppress_body(p,t) then finish(p,'body_hide_failed');return false,'body_hide_failed' end
 if not emit(p,'begin','ready',s) then finish(p,'log_failed');return false,'log_failed' end
 return true,'ready'
end
-- One opt-in per perspective session, before the first pose or camera
-- query. Never take a filename or allow directory traversal / Windows aliases.
local function view_directory(dir,run)
 if type(dir)~='string' or #dir>215 or not dir:match('^[A-Za-z]:/[A-Za-z0-9 _.()/%-]+$') or dir:find('//',1,true) then return false end
 if not dir:match('/runtime/evidence/gameplay%-kcd%-%d%d%d%d%d%d%d%d%-%d%d%d%d%d%d%-'..run..'$') then return false end
 for segment in dir:sub(4):gmatch('[^/]+') do
  if segment:match('[ .]$') then return false end
  local device=segment:match('^[^.]*'):upper():gsub(' +$','')
  if device=='CON' or device=='PRN' or device=='AUX' or device=='NUL' or device:match('^COM[1-9]$') or device:match('^LPT[1-9]$') then return false end
 end
 return true
end
function MineCome.GameplayMovementViewChannel(run,dir,combat,follow_starts)
 local p=state.active
 if not token(run) or not p or p.run~=run or p.stopping or p.terminal or not p.allow_perspective then return false,'inactive' end
 if p.sequence~=0 or p.view_sequence~=0 or p.view_channel~=nil then return false,'view_channel_unavailable' end
 if not view_directory(dir,run) then return false,'view_channel_path' end
 if combat~=nil and combat~=true then return false,'combat_channel_profile' end
 if follow_starts~=nil and (follow_starts~=true or not p.flight) then return false,'walk_camera_profile' end
 p.follow_starts=follow_starts
 p.view_channel=dir
 if combat then p.combat_replies={projectile=true,blast=true} end
 return true,'ready'
end
-- The same verified KCD2 1.5.5 CryAction.SaveXML binding and Data/sample
-- definition used by the camera above. One request can be outstanding in
-- each stream. Only a successful write may replace that request's log.
function MineCome.GameplayMovementCombatReply(run,kind,payload)
 local p=state.active
 if not p or p.run~=run or p.stopping or p.terminal or not p.view_channel or
    not p.combat_replies or not p.combat_replies[kind] or type(payload)~='string' or
    #payload==0 or #payload>4000 then return false end
 local save=field(CryAction,'SaveXML')
 if type(save)=='function' then
  local ok,written=pcall(save,p.view_channel..'/camera-layout.xml',p.view_channel..'/'..kind..'-reply.xml',{sample=payload})
  if ok and written==true then return true end
 end
 -- Never re-arm a failed stream or retry the corresponding game action.
 p.combat_replies[kind]=nil
 return false
end
-- One small call around each pose/sample, instead of repeating the entire
-- error handler twice in a length-limited console URL. Keep the same
-- rejection receipt even if the wrapped call already ended the session.
function MineCome.GameplayMovementCheck(run,ok,why)
 if ok~=false or not token(run) then return end
 if type(why)~='string' or not why:match('^[a-z_]+$') then why='invalid_reason' end
 System.LogAlways('[MineComeGameplayMovement] {"schema":1,"run":"'..run..'","event":"rejected","result":"'..why..'"}')
end
-- A missing observation can combine three server steps, including one
-- already owed after a duplicate. Only spend that time for a continuation
-- of the previous level stride. No per-packet tolerance or remaining credit.
local function coalesced_stride(last,target,d,elapsed,credit,speed)
 local origin=last.stride_origin
 if not origin or credit<=0 or elapsed<90 or elapsed>150 or
    d>speed*math.min(150,elapsed+credit)*.001 or math.abs(target.z-last.target.z)>.001 then return false end
 local dx=target.x-last.target.x-3*(last.target.x-origin.x)
 local dy=target.y-last.target.y-3*(last.target.y-origin.y)
 return dx*dx+dy*dy<=.01
end
-- Vanilla advances in 50 ms ticks. A server observation can repeat the
-- previous position while the next one contains two accepted moves. Keep at
-- most one unused tick from the preceding intervals. Consume it
-- once. Do not pool the fixed tolerance, bank idle time, carry credit over
-- lifecycle changes or change a diagnostic profile's speed checks.
local function motion_window(p,target,seq,source_ms,lifecycle,gliding,falling,riptide,mount,mount_change,requested_mode)
 local last=p.latest
 local elapsed=source_ms-last.source_ms
 local d=distance(target,last.target)
 -- A vanilla boarding ray reaches the near face. Account for the
 -- different seats and the shorter move to safe feet on dismount.
 -- Neither edge borrows or earns elapsed movement credit.
 if not lifecycle and not p.lifecycle and mount_change then
  local limit=mount=='horse' and 6.55 or (mount=='minecart' or mount=='boat') and 5.6 or 3.1
  return d<=limit,0,false
 end
 -- The first ordinary observation can include the last boosted tick.
 -- Riptide has its own eye/pose state, independent of Elytra gliding.
 local rapid=gliding==true or last.gliding or riptide==true or last.riptide
 local fall=not lifecycle and not p.lifecycle and target.z<last.target.z and
  (falling==true or last.falling or mount=='horse' and last.horse)
 local speed=rapid and 80 or p.max_speed
 local spent=d*1000/speed
 local buffered=p.flight and p.allow_perspective and not p.lifecycle and not lifecycle and (riptide==true)==last.riptide
 -- An overwritten observation can preserve unspent credit. Only the
 -- bounded steady-stride case below may use it in the gap itself.
 local credit=buffered and (gliding==true)==last.gliding and (last.spare or 0) or 0
 local extra=elapsed<90 and credit or 0
 local carry=seq>last.seq+1 and elapsed<=150 and credit or extra
 local budget=(elapsed+extra)*.001
 local ok=d<=.5+speed*budget
 if fall and not rapid then
  -- A vanilla fall approaches 3.92 m/tick vertically. It never authorizes
  -- a faster lateral move, an ascent, or movement beyond admitted terrain.
  local dx=target.x-last.target.x;local dy=target.y-last.target.y
  local lateral=math.sqrt(dx*dx+dy*dy)
  ok=d<=.5+80*budget and lateral<=.5+p.max_speed*budget
  spent=math.max(lateral*1000/p.max_speed,d*1000/80)
 end
 if not ok and buffered and not rapid and not falling and not last.falling and not mount and
    requested_mode==p.requested_mode and seq==last.seq+2 and
    coalesced_stride(last,target,d,elapsed,credit,speed) then return true,0,true end
 local spare=0
 -- A duplicate, one normal step and a double step may land across
 -- three observations. Carry only unspent time through the middle
 -- one, never more than a single 20 Hz tick. A moving sample always
 -- consumes at least one tick, even when vertical/lateral travel is tiny.
 if buffered then spare=math.min(50,math.max(0,elapsed+carry-(d==0 and 0 or math.max(50,spent)))) end
 return ok,spare,d>.5+speed*elapsed*.001 and not fall
end
-- For consecutive, near-collinear walking or gliding steps, use the remaining
-- confirmed distance to pace the next segment. Early arrivals leave a
-- small reserve for late ones. This is interpolation only: neither
-- speed nor timing can move the actor beyond the latest accepted feet.
local function stride_duration(p,target,t,delta,duration,glide,falling,skipped,rise)
 local a=p.latest.target
 local dx,dy,dz=target.x-a.x,target.y-a.y,glide and target.z-a.z or 0
 local rx,ry,rz=a.x-p.segment.from.x,a.y-p.segment.from.y,glide and a.z-p.segment.from.z or 0
 local step=dx*dx+dy*dy+dz*dz
 if step<=.0004 or step>(glide and 16 or .4096) or
    dx*rx+dy*ry+dz*rz<=.92*math.sqrt(step*(rx*rx+ry*ry+rz*rz)) then return duration end
 -- A rocket can move over 1.6 m per tick. Running out of the previous
 -- segment (or clamping a backlog to half a step) visibly snaps the
 -- camera. Keep the measured 3D stride speed and ease out timing error
 -- only while two successive, aligned flying poses are current.
 if glide then
  if p.latest.first or delta<.008 or delta>.10 or t-p.latest.received>.11 then return duration end
  local prev=p.segment.step2
  if p.latest.stationary and (not prev or t-p.segment.sampled_at>.130) then return duration end
  -- Two vanilla moves can land together even on consecutive IDs.
  -- Fast, aligned travel can identify that double step without a gap.
  -- For a slower glide, require a missing update or a repeated pose.
  -- Normalize the stride estimate only for comparable lengths.
  -- The endpoint and speed proof stay unchanged.
  if prev and (skipped or p.latest.stationary or prev>=1) and step>=prev*3 and step<=prev*4.9 then step=step*.25 end
  local remaining=math.sqrt((target.x-p.last_owned.x)^2+(target.y-p.last_owned.y)^2+(target.z-p.last_owned.z)^2)
  local ratio=remaining/math.sqrt(step)
  -- Reserve a little more of the confirmed path for about half a
  -- second after a phase change. A new segment drops this history
  -- after a sharp turn, a gap, a landing or an ownership change.
  local late=p.segment.late_glide
  if skipped or p.latest.stationary or math.abs(delta-.05)>.020 then late=t+.47 end
  local phase=late and t<late and .8 or .36
  local speed=1+math.max(-.12,math.min(.12,.16*(ratio-1-phase)))
  return math.min(SMOOTH,ratio*.05/speed),nil,step,nil,late
 end
 -- Descending a cell edge can alternate a short stride, an echo,
 -- a second drop and a step up onto the next support. Smooth only
 -- the horizontal rate, including pairs across one missing sample.
 -- Never use the recovery pace for an airborne ascent or a deep fall.
 local fall=falling or p.latest.falling
 local prev=p.segment
 local distance_z=target.z-a.z
 local projected=(a.x-p.last_owned.x)*dx+(a.y-p.last_owned.y)*dy
 local comparable=prev.walk and step>=prev.walk^2*.75 and step<=prev.walk^2*1.33
 -- For a single taller stride require the server's support check on
 -- both ends of this exact move. Never infer it on a sequence gap.
 local measured=rise and not skipped and not fall and distance_z>.30 and distance_z<=.6001 and step<=.1024
 local climb=comparable and not fall and not p.latest.stationary and distance_z>=0 and
  (measured or distance_z<=.30 and t>=(prev.descent_until or 0)) and
  (distance_z>.08 and t+.45 or prev.climb_until and t<prev.climb_until and prev.climb_until)
 -- Dropping straight from the descent controller to a half-step cap
 -- while most of a step is still owed caused a 6 m/s pulse. Allow up
 -- to five aligned walking ticks to clear that backlog.
 local settling=prev.descent_until and t<prev.descent_until+.25 and prev.walk and prev.step2 and
  projected>step*.5 and comparable and math.abs(distance_z)<=.08
 -- One missing observation can combine the first two small drops
 -- (78.4 + 155.2 mm) or two supported rises. Require two matching
 -- horizontal strides. A rise also needs two ticks of source time
 -- within the same tolerance as the stride estimator.
 local pair=skipped and prev.walk and step>=(1.55*prev.walk)^2 and step<=(2.3*prev.walk)^2 and
  (fall and distance_z>=-.234 and distance_z<0 or not fall and not p.latest.stationary and
    delta>=.075 and distance_z>=0 and distance_z<=.60)
 -- On the second gravity tick the player can land up to another
 -- 155.2 mm below an already accepted 78.4 mm drop. Preserve the
 -- horizontal pace only for that adjacent, grounded observation.
 local landing=prev.walk and prev.small_drop and p.latest.falling and not p.latest.stationary and
  not falling and not skipped and delta>=.03 and delta<=.07 and distance_z>=-.156 and
  distance_z<-.085 and math.abs(a.z-p.last_owned.z)<=.085 and step<=prev.walk^2*1.33
 local echo=comparable and p.latest.stationary and not fall and math.abs(distance_z)<=.08
 if prev.walk and (pair or measured or climb or echo or fall or distance_z<-.001 or t<(prev.descent_until or 0) or settling) and
    delta>0 and delta<=.120 and t-prev.sampled_at<=.135 and (distance_z>=-.085 and distance_z<=.30 or pair or measured or landing) and
    math.abs(a.z-p.last_owned.z)<=(climb and prev.climb_until and .6001 or .31) and (not falling or distance_z<=.001) then
  local raw=math.sqrt(step)
  local paired=(skipped or p.latest.stationary or delta>.075 or raw>.32) and raw>=prev.walk*1.55 and raw<=prev.walk*2.3
  local stride=paired and raw*.5 or raw
  if stride>=prev.walk*.58 and stride<=prev.walk*1.5 then
   local mean=prev.walk+.12*(stride-prev.walk)
   local remaining=math.sqrt((target.x-p.last_owned.x)^2+(target.y-p.last_owned.y)^2)
   local ahead=projected/(raw*mean)
   -- A climb has no airborne echo to wait for. Reserve a quarter
   -- stride there and keep at least 60 ms for the vertical transition.
   -- Once the descent window closes, drain the excess gradually
   -- before returning to the level controller's half-stride cap.
   local recovery=settling and t>=(prev.descent_until or 0)
   local reserve=(climb or recovery) and .25 or .76
   -- A late arrival uphill can leave almost no stride for the next
   -- frame. Rebuild the reserve only during measured delivery jitter.
   -- Ease back to the usual quarter stride at half a step in hand.
   if climb and ahead<.5 and p.jitter_until and t<p.jitter_until then
    reserve=math.min(.76,.25+2*(.5-ahead))
   end
   local speed=mean*20*(1+math.max(-.16,math.min(.16,.12*(ahead-reserve))))
   local pace=remaining/speed
   if climb and distance_z>.08 then pace=math.max(.06,pace) end
   -- Like the level path, include only time already charged to this
   -- frame. The remaining window after receipt still ends at 100 ms.
   return math.min(SMOOTH+math.min(t-p.last_clock,1/30),pace),nil,stride*stride,mean,nil,climb or nil
  end
 end
 if step>.1024 or skipped or fall or p.latest.stationary or p.latest.first then return duration end
 if math.abs(target.z-a.z)>.08 or math.abs(a.z-p.last_owned.z)>.08 then return duration end
 -- A walking packet accepted early and an end-of-tick sample can
 -- alternate 17/83 ms while the actual steps still span 50 ms each.
 -- Only comparable consecutive strides qualify for that phase change.
 local prior=p.segment.step2
 local steady=prior and step>=prior*.75 and step<=prior*1.33
 if (delta<.03 or delta>.07) and (not steady or delta<.01 or delta>.09) then return duration end
 local cadence=steady and .05 or .05+.25*math.max(0,delta-.05)
 local owed=projected+(a.z-p.last_owned.z)*dz
 -- Keep up to one confirmed step across an early walking packet.
 -- Ordinary delivery needs only half a step and an 18 ms jitter reserve.
 local previous=p.segment.reserve or 0
 local early=steady and delta<.03 or previous>.018
 local behind=math.max(0,math.min(early and 1 or .5,owed/step))
 local reserve=math.min(early and .05 or .018,math.max(0,previous+(steady and .05 or delta)-(t-p.latest.received)-.0005))
 local pace=math.min(SMOOTH,cadence*(1+.7*behind)+.3*(reserve+.002))
 -- The engine clock can slow sharply while 50 ms source steps keep
 -- arriving. With a full stride still to travel, the half-step cap
 -- above could force nearly double speed. Aim for at most 1.25x and
 -- use only the frame already charged below plus the original 100 ms.
 if steady and prev.walk and owed>step*.75 then
  local window=SMOOTH+math.min(t-p.last_clock,.05)
  pace=math.max(pace,math.min(window,.04*(1+owed/step)))
 end
 -- Crossing a shallow cell edge should not produce a sharp vertical bob.
 if math.abs(target.z-p.last_owned.z)>.04 then pace=math.max(.06,pace,(pace+duration)*.5) end
 return pace,reserve,step
end
-- Both protocols use the same monotonic epoch. A terminal pose may skip
-- the speed check exactly once, after its own origin has a native receipt.
local relocation_origin={respawn='dead',arrive='depart'}
local function relocation_complete(life)
 return life.acked and relocation_origin[life.phase]~=nil
end
local function matches_frozen(v,frozen)
 -- Equality of the coordinates on the wire, even at the origin where a
 -- squared distance can round down to zero on the native float build.
 return vector(v) and v.x==frozen.x and v.y==frozen.y and v.z==frozen.z
end
local function departure(p,s,t)
 return {seq=p.sequence,at=t,camera=copy(s.camera),forward=copy(s.forward)}
end
-- Use exactly the same confirmed segment on the first-step and timer
-- paths. Both execute on the tools game thread. Neither can extrapolate.
local function position_at(p,t)
  local f=p.latest.first and 1 or math.max(0,math.min(1,(t-p.segment.started)/p.segment.duration))
  -- A paired update can take two ticks to reach a slope. Spend the
  -- last part of a confirmed stride more slowly when an update
  -- runs late. At the join, speed is continuous. The endpoint
  -- is fixed at the original receipt + SMOOTH, even across an echo.
  local q=p.segment
  if q.walk and q.step2 and not p.latest.first then
   -- Even on a slope, reserve only the last tenth of the stride.
   -- Starting earlier slows the feet before the next on-time packet.
   -- Leave enough time to taper on a late update at 30 Hz too.
   local join=math.min(q.sampled_at+.055,q.started+q.duration*.9)
   local span=q.sampled_at+SMOOTH-join
   if t>join and q.started<=join and t<q.sampled_at+SMOOTH then
    local left=q.duration-(join-q.started)
    if left>.004 and left<span then
     local u=(t-join)/span
     f=1-(1-u)*left/(q.duration*(1+(span/left-1)*u))
    end
   end
  end
  -- Retiming an unfinished step can halve the speed in one frame.
  -- With 0 <= ease <= 1 this curve stays monotone and fixes both ends.
  if q.ease then f=f+q.ease*f*(1-f) end
  local a,b=p.segment.from,p.latest.target;local target=f==1 and copy(b) or {x=a.x+(b.x-a.x)*f,y=a.y+(b.y-a.y)*f,z=a.z+(b.z-a.z)*f}
  return target,f
end
local function write_feet(p,target)
   local ok,v=pcall(p.entity.SetWorldPos,p.entity,copy(target));local observed=snapshot()
   if not ok or v==false or observed.entity~=p.entity or observed.id~=p.id or distance(observed.position,target)>0.05 then return nil end
   return observed
end
-- Both fast paths use the same game-thread callback checks,
-- original segment and timer. A late or already-started segment waits
-- for its normal timer. A failed real write still stops the session.
local function write_start(p,s,t)
 if p.applied<=0 or p.latest.stationary or t~=p.latest.received or t-p.last_clock>.030 or
    distance(s.position,p.segment.from)>=.0001 then return nil end
 local target,f=position_at(p,t)
 if f<=0 or f>=.25 or distance(target,s.position)<=.0001 then return nil end
 local observed=write_feet(p,target)
 if not observed then return nil,'position_write_failed' end
 if observed.position.z>s.position.z+.0001 then p.drop_path=nil end
 p.writes=p.writes+1;p.last_owned=copy(observed.position);p.segment.leading=nil
 local issue=safe(observed,p)
 if issue then return observed,issue end
 -- SetWorldPos advances the feet immediately but the normal camera
 -- follows one frame later. Bind only a reconciled, standing eye to
 -- the actual movement. Never use the requested endpoint or submit
 -- a camera if the engine already moved it or the player turned.
 if p.follow_starts and (p.segment.walk or p.segment.short_start) and not p.low_calibration and not p.standing_eye and
    not p.low_head and not p.resume_head and not p.camera_owned and restored(s,p) and
    s.camera.z-s.position.z>1.42 and s.camera.z-s.position.z<1.8 and
    distance(observed.camera,s.camera)<.001 and distance(s.forward,s.head_direction)<.001 and
    distance(s.head_direction,observed.head_direction)<.001 and math.abs(s.forward.z)<.42 and
    distance(s.camera,observed.position)<2 then
  local forward,right=horizontal_basis(s.head_direction)
  local delta=plus(s.camera,scale(s.position,-1))
  p.walk_eye={x=dot(delta,right),y=dot(delta,forward),z=delta.z}
  local ok,why=update_camera(p,t,observed.head_direction)
  if not ok then return nil,why end
  observed=snapshot()
  return observed,safe(observed,p)
 end
 return observed
end
function MineCome.GameplayMovementPose(run,seq,source_ms,x,y,z,requested_mode,camera_generation,lifecycle,epoch,from_x,from_y,from_z,eye_height,gliding,falling,solo_start,riptide,minecart,horse,boat,terrain_rise)
 local p=state.active;if not token(run) or not p or p.run~=run then return false,'inactive' end
 local target={x=x,y=y,z=z};local t=clock();local reason
 local life=p.lifecycle;local from={x=from_x,y=from_y,z=from_z};local relocate=false;local new_epoch=false
 local mount=minecart==true and 'minecart' or horse==true and 'horse' or boat==true and 'boat' or nil
 local supplied=(minecart~=nil and 1 or 0)+(horse~=nil and 1 or 0)+(boat~=nil and 1 or 0)
 local mounted_before=p.latest and (p.latest.minecart==true or p.latest.horse==true or p.latest.boat==true)
 local mount_change=p.latest and (mount~=nil)~=mounted_before
 if p.stopping then return false,'stopping' end
 if eye_height~=nil and (not finite(eye_height) or eye_height<.35 or eye_height>1.7) then reason='eye_height_invalid'
 elseif gliding~=nil and type(gliding)~='boolean' then reason='gliding_mode_invalid'
 elseif falling~=nil and (type(falling)~='boolean' or falling and (gliding or not p.flight or not p.allow_perspective or lifecycle~=nil)) then reason='falling_mode_invalid'
 elseif gliding==true and (not p.flight or not finite(eye_height) or math.abs(eye_height-.4)>.0001) then reason='gliding_profile_invalid'
 elseif terrain_rise~=nil and (terrain_rise~=true or not p.flight or not p.allow_perspective or gliding~=false or
        not finite(eye_height) or falling~=nil or lifecycle~=nil or solo_start~=nil or riptide~=nil or supplied>0) then
  reason='terrain_rise_profile_invalid'
 elseif supplied>0 and (not mount or supplied~=1 or not p.flight or not p.allow_perspective or
        gliding~=false or not finite(eye_height) or falling~=nil or lifecycle~=nil or solo_start~=nil or riptide~=nil) then
  reason=boat~=nil and 'boat_profile_invalid' or horse~=nil and 'horse_profile_invalid' or 'minecart_profile_invalid'
 elseif mount and p.last_mount and p.last_mount~=mount then reason='mount_transition_invalid'
 elseif riptide~=nil and (riptide~=true or not p.flight or not p.allow_perspective or gliding~=false or
        not finite(eye_height) or falling~=nil or lifecycle~=nil or solo_start~=nil) then reason='riptide_profile_invalid' end
 if reason then finish(p,reason);return false,reason end
 if lifecycle~=nil then
  local origin=relocation_origin[lifecycle]
  local travel=lifecycle=='depart' or lifecycle=='arrive'
  if not p.allow_perspective or (not origin and lifecycle~='dead' and lifecycle~='depart') or
     not finite(epoch) or epoch<1 or epoch>10000000 or epoch~=math.floor(epoch) then reason='lifecycle_invalid'
  -- Minecraft checks alive/onGround. A departure here still needs a live
  -- predecessor and cannot inherit the larger airborne velocity allowance.
  elseif travel and (gliding or not p.latest or p.latest.gliding or p.latest.riptide or p.latest.falling or mounted_before) then reason='travel_pose_invalid'
  elseif not origin then
   new_epoch=not life or (relocation_complete(life) and epoch>life.epoch)
   if from_x~=nil or from_y~=nil or from_z~=nil then reason='lifecycle_invalid'
   elseif not new_epoch and (life.phase~=lifecycle or life.epoch~=epoch or not matches_frozen(target,life.target)) then
    reason=travel and 'departure_epoch_changed' or 'death_epoch_changed'
   elseif new_epoch and epoch<=(p.respawn_epoch or 0) then reason='respawn_epoch_replayed' end
  elseif not life or life.epoch~=epoch or not matches_frozen(from,life.from) then
   reason=travel and 'arrival_identity_changed' or 'respawn_identity_changed'
  elseif life.phase==origin then
   if not life.acked then reason=travel and 'departure_unacknowledged' or 'death_unacknowledged' else relocate=true end
  elseif life.phase~=lifecycle then reason='lifecycle_pair_changed'
  elseif not matches_frozen(target,life.target) then reason=travel and 'arrival_target_changed' or 'respawn_target_changed' end
 elseif epoch~=nil or from_x~=nil or from_y~=nil or from_z~=nil then reason='lifecycle_invalid'
 elseif life and not relocation_complete(life) then
  reason=(life.phase=='depart' or life.phase=='arrive') and 'arrival_unacknowledged' or 'respawn_unacknowledged'
 end
 if reason then finish(p,reason);return false,reason end
 if (p.allow_perspective and (not finite(requested_mode) or requested_mode<0 or requested_mode>2 or requested_mode~=math.floor(requested_mode))) or (not p.allow_perspective and requested_mode~=nil) then reason='perspective_request_invalid'
 elseif (p.allow_perspective and (not finite(camera_generation) or camera_generation<1 or camera_generation>10000000 or camera_generation~=math.floor(camera_generation) or p.latest and camera_generation<p.latest.camera_generation)) or (not p.allow_perspective and camera_generation~=nil) then reason='camera_geometry_generation_invalid'
 elseif not finite(seq) or seq<1 or seq>10000000 or seq~=math.floor(seq) or seq<=p.sequence then reason='sequence_replayed_or_invalid'
 elseif not finite(source_ms) or source_ms<0 or source_ms>86400000 or (p.latest and source_ms<=p.latest.source_ms) then reason='source_time_invalid'
 elseif not inside(p,target,0) then reason='target_outside_capture'
 elseif not t or t<p.last_clock or t>=p.deadline or (p.latest and t-p.latest.received>LEASE) then reason='source_lease_expired'
 elseif p.dialogue and (not matches_frozen(target,p.dialogue.target) or requested_mode~=0 or not eye_height or
        not same_eye(eye_height,1.62) or gliding~=false or falling or solo_start~=nil or terrain_rise or
        riptide or mount or lifecycle) then reason='dialogue_pose_changed'
 end
 local spare=0
 if not reason and not relocate and p.latest then
  local ok,remaining,used=motion_window(p,target,seq,source_ms,lifecycle,gliding,falling,riptide,mount,mount_change,requested_mode)
  if not ok then reason='source_velocity_invalid'
  elseif used then p.batched_steps=(p.batched_steps or 0)+1 end
  spare=remaining
 end
 if reason then finish(p,reason);return false,reason end
 local continuing=lifecycle~=nil and life~=nil and life.phase==lifecycle and life.epoch==epoch
 local first=p.sequence==0 or relocate or (continuing and p.latest and p.latest.first)
 if new_epoch or relocate then
  p.respawn_epoch=epoch
  p.lifecycle={phase=lifecycle,epoch=epoch,from=copy(relocate and from or target),target=copy(target),created=t,acked=false}
 elseif lifecycle==nil then p.lifecycle=nil end
 -- A 20 Hz pose stream otherwise restarts a 100 ms segment halfway through
 -- every step. Follow the source cadence with a short cushion. Use at most
 -- one recent tick of elapsed time so a packet arriving just before a tick
 -- doesn't freeze that frame. Never advance past the confirmed endpoint.
 -- Only an ordinary unmounted observation separates two mount types.
 -- A spin, flight pose or relocation cannot stand in for that observation.
 if mount then p.last_mount=mount
 elseif not lifecycle and not gliding and not riptide and not falling then p.last_mount=nil end
 if mount_change then
  p.step_readback=nil;p.jitter_until=nil;p.drop_path=nil
  if p.pending_view then p.pending_view.before_step=nil end
 end
 local continuous=p.allow_perspective and not first and not lifecycle and not life and not mount_change and
  (gliding==true)==p.latest.gliding and (riptide==true)==p.latest.riptide
 local ordinary=continuous and requested_mode==p.requested_mode
 local same_path=ordinary or continuous and gliding
 local hold=same_path and not p.latest.first and distance(p.latest.target,target)==0
 -- Landing belongs to the interpolation, not to the most recent packet.
 -- The host can receive more than one grounded pose while finishing the
 -- same descent. A new lateral move never renews the landing segment.
 local descend=(ordinary and (falling==true or p.latest.falling or horse==true and p.latest.horse) or
  mount_change and falling==true) and target.z<p.last_owned.z
 if not continuing and not hold then
  local duration,reserve,step2,walk,late,climb=SMOOTH;local started=t;local leading=false
  -- An F5 perspective change must not reset a live flight's cadence.
  if same_path then
   local delta=(source_ms-p.latest.source_ms)*.001
   -- A confirmed endpoint must last through late packets as well as
   -- on-time ones. Restore the larger cushion for an uneven input stream.
   if math.abs((t-p.latest.received)-delta)>.006 and not p.latest.first then
    p.jitter_until=t+.18
   end
   local cushion=p.jitter_until and t<p.jitter_until and .015 or .004
   duration=math.min(SMOOTH,math.max(.05,delta)+cushion)
   if not mount and (p.latest.first or p.latest.stationary) and distance(p.last_owned,p.latest.target)<.0001 and distance(p.latest.target,target)<=.32 then
    -- An accepted first stride can arrive on the same clock as the last
    -- timer. Apply a small fraction on this frame, within the confirmed path.
    started=t-.012
    -- A direct view in this same command would see the old camera. Only
    -- a first level or shallow stride may defer one view until the timer
    -- has written and verified the first part of the confirmed segment.
    leading=p.view_channel and requested_mode==0 and not p.camera_owned and
     not p.extended_look and same_eye(eye_height,1.62) and not falling and not gliding and not riptide and
     not p.latest.falling and math.abs(p.last_owned.z-target.z)<=.08 and
     (p.last_owned.x-target.x)^2+(p.last_owned.y-target.y)^2>.005^2
   else
    -- A landing can replace a repeated airborne packet and a short
    -- stride. Preserve the measured horizontal pace only through that
    -- single shallow drop. stride_duration still checks direction,
    -- length, source cadence and the previous confirmed segment.
    local landed=ordinary and p.latest.falling and not falling and not gliding and p.segment.walk and not p.latest.stationary and
     seq==p.latest.seq+3 and delta>=.05 and delta<=.12 and target.z<p.latest.target.z and
     p.latest.target.z-target.z<=.085
    if landed then
     local d2=(target.x-p.latest.target.x)^2+(target.y-p.latest.target.y)^2
     landed=d2>=(1.55*p.segment.walk)^2 and d2<=(2.3*p.segment.walk)^2
    end
    if not mount and not riptide and (seq==p.latest.seq+1 or seq==p.latest.seq+2 and (gliding or p.segment.walk) or landed) then
     duration,reserve,step2,walk,late,climb=stride_duration(p,target,t,delta,duration,gliding,falling,seq>p.latest.seq+1,terrain_rise)
    end
    -- At 30 FPS a 16 ms cap throws away half a frame on arrival
    -- and doubles the apparent step on the next tick. Count up to
    -- one 30 Hz frame on a confirmed slope. The aligned level path
    -- returns a reserve (including zero) and accounts for up to one
    -- 50 ms step. Never charge more than the frame actually elapsed.
    local elapsed=p.segment.walk and step2 and (reserve~=nil and .05 or 1/30) or cushion>.01 and .016 or 1/60
    started=math.max(p.last_clock,t-elapsed)
    -- A withheld walk can deliver several complete strides at once. The
    -- previous segment must still point along that path. Pace the distance
    -- already owed without borrowing any time beyond the new endpoint.
    local prior=p.segment.walk
    if prior and prior>.035 and prior<=.32 and seq>p.latest.seq+1 and not mount and not gliding and not riptide and
       not p.latest.stationary and delta>=.05 and delta<=.25 and math.abs(target.z-p.last_owned.z)<=.31 then
     local a,b=p.latest.target,p.segment.from
     local x,y=target.x-a.x,target.y-a.y
     local dx,dy=a.x-b.x,a.y-b.y
     local length=math.sqrt(x*x+y*y)
     local count=math.floor(length/prior+.5)
     if count>=2 and count<=5 and count<=seq-p.latest.seq and math.abs(length-count*prior)<=.25*prior and
        x*dx+y*dy>.96*length*math.sqrt(dx*dx+dy*dy) then
      local left=math.sqrt((target.x-p.last_owned.x)^2+(target.y-p.last_owned.y)^2)
      if left>2*prior then
       started=math.max(p.last_clock,t-1/30)
       -- At most 20% over the last steady pace unless the 100 ms limit binds.
       duration=math.min(SMOOTH+(t-started),math.max(duration,left/(24*prior)))
       step2,walk=prior*prior,prior
      end
     end
    end
   end
  end
  if not walk and ordinary and not mount and not gliding and not riptide and p.flight and
     seq==p.latest.seq+1 and math.abs(target.z-p.latest.target.z)<=.085 then
   local stride=math.sqrt((target.x-p.latest.target.x)^2+(target.y-p.latest.target.y)^2)
   if stride>.02 and stride<=.32 then walk=stride end
  end
  -- One idle report can be overwritten by a grounded start before
  -- the host reads it. A confirmed first step can still use the
  -- measured eye. It cannot supply the missing stride to the pacer.
  local short_start=leading and ordinary and p.latest.stationary and seq==p.latest.seq+2 and
   source_ms-p.latest.source_ms<=100 and (target.x-p.last_owned.x)^2+(target.y-p.last_owned.y)^2>.02^2
  local descent=walk and (target.z<p.latest.target.z-.001 and t+.45 or p.segment and p.segment.descent_until)
  -- A repeated or coalesced update can also interrupt a level walk.
  -- Use the same recovery pace for up to five subsequent ticks.
  if walk and step2 and (p.latest.stationary or seq>p.latest.seq+1) then
   descent=math.max(descent or 0,t+.25)
  end
  p.segment={from=copy(p.last_owned),started=started,duration=duration,reserve=reserve,step2=step2,
   walk=walk,sampled_at=t,late_glide=late,climb_until=climb,descent_until=descent,
   small_drop=walk and step2 and falling and seq==p.latest.seq+1 and
    p.latest.target.z-target.z>=.075 and p.latest.target.z-target.z<=.085,
   descend=descend,leading=leading and seq or nil,short_start=short_start}
 elseif hold and gliding and p.segment.step2 and not p.latest.stationary and t-p.segment.sampled_at<.070 then
  -- An early echo can precede the next packet by a full tick plus
  -- transport jitter. Only stretch an unfinished, moving segment once.
  local prev=p.segment
  local at=math.max(p.last_clock,t-.016)
  local left=prev.duration-(at-prev.started)
  local horizon=math.min(.068,prev.sampled_at+SMOOTH-at) -- Never renew the original movement window.
  if left>.002 and left<horizon and distance(p.last_owned,target)>.001 then
   prev.from=copy(p.last_owned);prev.started=at;prev.duration=horizon
  end
 elseif hold and not mount and requested_mode==0 and not p.camera_owned and not p.extended_look and
        not p.latest.falling and not gliding and not riptide and
        same_eye(p.eye_height,1.62) and same_eye(eye_height,1.62) then
  -- Feet can repeat with the first airborne flag one tick before
  -- the first drop at a cell edge. Retime the remaining distance
  -- once within 100 ms. Keep the camera handoff on the ground.
  local prev=p.segment
  if prev.walk and not p.latest.stationary and t-prev.sampled_at<.075 and
     not prev.leading and (not prev.descend or math.abs(prev.from.z-target.z)<=.085) and not p.step_readback and
     not (p.pending_view and p.pending_view.before_step) then
   -- Count the elapsed part of a slow frame only once. The rest
   -- of a 50 ms tick can cushion the next accepted step.
   local at=math.max(p.last_clock,t-(prev.step2 and 1/30 or .016))
   local left=prev.duration-(at-prev.started)
   local horizon=math.min(.066,prev.sampled_at+SMOOTH-at)
   if left>.002 and left<horizon then
    prev.from=copy(p.last_owned);prev.started=at;prev.duration=math.min(horizon,left+math.min(.04,.05-(t-at)))
    if prev.step2 and t-at>1/75 then
     -- Blend from 75 to 60 FPS. Bound the starting slope by the
     -- old rate and keep the deadline of the original sample.
     prev.ease=math.min(1,prev.duration/left-1,300*(t-at-1/75))
    end
   end
  end
  if not falling then
   -- An accepted packet and the end-of-tick observation can report
   -- identical feet. Keep the same camera handoff across this hold.
   -- Keep the original start and readback time on leading segments.
   if p.segment.leading==p.sequence then p.segment.leading=seq end
   local step=p.pending_view and p.pending_view.before_step
   if step and step.seq==p.sequence then step.seq=seq end
   if p.step_readback and p.step_readback.seq==p.sequence then p.step_readback.seq=seq end
  end
 end
 -- A hit can arrive after the pose reporting the end of a spin. Keep a
 -- bounded history of accepted feet, with one contact per contiguous spin.
 if lifecycle or mount then p.spin=nil
 elseif riptide then
  if not p.latest or not p.latest.riptide then p.spin={poses={}}end
  local poses=p.spin.poses
  if poses then
   while #poses>0 and (#poses>=16 or t-poses[1].at>.3)do table.remove(poses,1)end
   poses[#poses+1]={at=t,feet=copy(target)}
  end
 end
 -- The terrain sampler runs at 10 Hz. Aim the low rings at the flight
 -- height likely to be occupied when the scan is read, never moving the
 -- player, changing the camera or extending a measured contact.
 local scan_z
 if gliding and p.latest and p.latest.gliding and not lifecycle then
  local dt=source_ms-p.latest.source_ms
  if dt>=25 and dt<=125 then
   scan_z=target.z+math.max(-1.5,math.min(1.5,(target.z-p.latest.target.z)*150/dt))
  end
 end
 -- Retain only a position, never a chain of earlier observations. A
 -- duplicate, cadence gap or change of state breaks the run.
 local stride_origin
 if ordinary and p.flight and not hold and not mount and not gliding and not riptide and
    not falling and not p.latest.falling and seq==p.latest.seq+1 and
    math.abs(target.z-p.latest.target.z)<=.001 and
    math.abs(source_ms-p.latest.source_ms-50)<=20 then
  stride_origin=p.latest.target
 end
 -- A shot can arrive after the next movement packet, while KCD2 is
 -- still interpolating the preceding step. Keep one actual predecessor,
 -- never an extrapolated eye or a chain across holds and relocations.
 local glide_from=ordinary and gliding and seq==p.latest.seq+1 and
  t-p.latest.received<=.1 and p.latest.target or nil
 local glide_stride=glide_from and source_ms-p.latest.source_ms>=30 and source_ms-p.latest.source_ms<=70
 p.latest={seq=seq,stride_origin=stride_origin,source_ms=source_ms,target=copy(target),scan_z=scan_z,received=t,first=first,camera_generation=camera_generation,
  gliding=gliding==true,glide_from=glide_from,glide_stride=glide_stride,riptide=riptide==true,minecart=minecart==true,horse=horse==true,boat=boat==true,
  falling=falling==true,spare=spare,stationary=hold};p.sequence=seq;p.eye_height=eye_height
 if p.allow_perspective then p.requested_mode=requested_mode end
 -- An accepted ground start can arrive alone before the next view is
 -- due. Do not issue a second command or publish a camera sample here.
 -- Remember the old camera for a view arriving before the next tick.
 if solo_start==seq and p.segment and p.segment.leading==seq and not p.pending_view and not hold then
  local s=snapshot();local why=safe(s,p)
  if why then finish(p,why);return false,why end
  local observed,err=write_start(p,s,t)
  if err then finish(p,err);return false,err end
  if observed then
   p.step_readback=departure(p,s,t)
   p.solo_writes=(p.solo_writes or 0)+1
  end
 end
 return true,'queued'
end
-- Dialogue temporarily lends KCD the visible player and the normal camera.
-- The guest must keep publishing the *same* standing pose. A hold or poll
-- never refreshes its lease or acknowledges an outstanding view.
-- IsInDialog: script_bind 2025_01_14 Human, WH/Triggers/TriggerBase.lua:464.
local function dialogue_owner(run,id)
 local p=state.active
 if not token(run) or not p or p.run~=run or MineCome._gameplay_movement~=state or p.stopping or p.terminal then return nil,'inactive' end
 if not finite(id) or id<1 or id>LIMIT or id~=math.floor(id) or
    (p.dialogue and id~=p.dialogue.token) or (not p.dialogue and id<=(p.last_dialogue_token or 0)) then return nil,'stale_token' end
 local t,reason=clock()
 if not t or t<p.last_clock or p.latest and t<p.latest.received then reason='clock_regressed'
 elseif t>=p.deadline then reason='session_expired'
 elseif p.latest and t-p.latest.received>LEASE then reason='source_lease_expired' end
 if reason then finish(p,reason);return nil,reason end
 return p,t
end
local function dialogue_floor(p,feet)
 -- As in terrain_session.lua, try a local static floor only on a clean
 -- terrain miss. A malformed or ambiguous hit cannot establish footing.
 local ray,terrain,scenery=field(Physics,'RayWorldIntersection'),ent_terrain,ent_static
 if type(ray)~='function' then return false end
 local function floor(mask,limit)
  if not finite(mask) or mask<=0 or mask>2147483647 or mask~=math.floor(mask) then return false end
  local hits={};local z=feet.z+.4
  local ok,n=pcall(ray,{x=feet.x,y=feet.y,z=z},{x=0,y=0,z=-.8},limit,mask,p.id,nil,hits)
  if not ok or field(Physics,'RayWorldIntersection')~=ray then return false end
  if n==0 and next(hits)==nil then return nil end
  local h=hits[1]
  if n~=1 or type(h)~='table' or next(hits)~=1 or next(hits,1)~=nil then return false end
  return finite(h.dist) and h.dist>=.2 and h.dist<=.6 and vector(h.pos) and
   distance(h.pos,{x=feet.x,y=feet.y,z=z-h.dist})<=.01 and vector(h.normal) and
   math.abs(dot(h.normal,h.normal)-1)<=.05 and h.normal.z>=.5
 end
 local supported=floor(terrain,1)
 if supported==nil then supported=floor(scenery,16) end
 return supported==true and terrain==ent_terrain and scenery==ent_static
end
local function at_rest(p,s)
 return dot(s.velocity,s.velocity)<=.2*.2 and distance(s.position,p.latest.target)<=.05 and
  distance(p.last_owned,p.latest.target)<=.05
end
local function dialogue_grounded(p,s)
 if not at_rest(p,s) or not dialogue_floor(p,s.position) then return false end
 -- Do not resume a replaced actor or changed pose across a binding call.
 local fresh=snapshot(true)
 return not safe(fresh,p,true) and distance(s.position,fresh.position)<=.01 and at_rest(p,fresh)
end
local function dialogue_abort(p,why)
 finish(p,why);return false,why
end
local function dialogue_stance(p,a,t)
 return p.allow_perspective and p.requested_mode==0 and p.body_hidden and not p.low_head and
   a and a.stationary and not p.lifecycle and not p.last_mount and not a.gliding and not a.falling and not a.riptide and
   p.eye_height and same_eye(p.eye_height,1.62) and t>=a.received and t-a.received<=.15
end
-- Advisory only. No token, clock or camera writes. Hold still requires an
-- idle camera, physical footing and a fresh native snapshot at press time.
function MineCome.GameplayMovementDialogueReady(run)
 local p,t=state.active,clock()
 return not not (p and t and p.run==run and not p.dialogue and not p.terminal and not p.stopping and
   t>=p.last_clock and t<p.deadline and dialogue_stance(p,p.latest,t))
end
function MineCome.GameplayMovementDialogueHold(run,id)
 local p,t=dialogue_owner(run,id);if not p then return false,t end
 local d,a=p.dialogue,p.latest
 if d then
  local s=snapshot(true);local why=safe(s,p,true)
  if why then return dialogue_abort(p,why) end
  if d.releasing or p.camera_owned then return false,'dialogue_settling' end
  if d.pending then
   if t-a.received>.15 or not dialogue_grounded(p,s) or not flag_clear(field(p.entity,'human'),'IsInDialog') then
    return false,'dialogue_settling'
   end
   d.pending=nil
  end
  return true,'held'
 end
 if p.pending_view or not dialogue_stance(p,a,t) then return false,'dialogue_not_ready' end
 local s=snapshot();local why=safe(s,p)
 if why then return false,why end
 if not flag_clear(field(p.entity,'human'),'IsInDialog') then return false,'dialogue_busy' end
 if not dialogue_grounded(p,s) then return false,'dialogue_not_grounded' end
 local owner,now=dialogue_owner(run,id)
 if owner~=p or p.dialogue or p.latest~=a or now<t or now-a.received>.15 or p.pending_view or
    not body_valid(p) then return false,'dialogue_not_ready' end
 p.last_dialogue_token=id;p.dialogue={token=id,target=copy(a.target)}
 p.spin=nil;p.step_readback=nil;p.walk_eye=nil;p.extended_look=nil;p.resume_head=nil;p.drop_path=nil
 if not restore_body(p) then return dialogue_abort(p,'body_restore_failed') end
 if p.camera_owned then
  local ok,reason=release_camera(p,now)
  if not ok then return dialogue_abort(p,reason) end
  if p.camera_owned then p.dialogue.pending=true;return false,'dialogue_settling' end
 end
 return true,'held'
end
function MineCome.GameplayMovementDialogueRelease(run,id)
 local p,t=dialogue_owner(run,id);if not p then return false,t end
 local d=p.dialogue
 if not d then return false,'dialogue_not_held' end
 local changed=safe(snapshot(true),p,true)
 if changed then return dialogue_abort(p,changed) end
 local speaking,ok=read(field(p.entity,'human'),'IsInDialog')
 if not ok or type(speaking)~='boolean' then return dialogue_abort(p,'dialogue_unreadable') end
 if speaking then d.releasing=nil;return false,'dialogue_settling' end
 -- The cinematic camera can outlive IsInDialog. Do not sample it as an
 -- aim, and require a new guest heartbeat after the release request.
 if not d.releasing then d.releasing=t;d.release_seq=p.sequence end
 if t-d.releasing>1.5 then return dialogue_abort(p,'dialogue_recovery_timeout') end
 if p.camera_owned or p.sequence<=d.release_seq or t-d.releasing<.05 or t-p.latest.received>.15 then
  return false,'dialogue_settling'
 end
 local s=snapshot();local why=safe(s,p,true)
 if why then return dialogue_abort(p,why) end
 if not normal(s) or distance(s.head_position,s.position)>3 or distance(s.camera,s.head_position)>.15 or
    distance(unit(s.forward),unit(s.head_direction))>.1 or not up_for(unit(s.head_direction)) or
    not dialogue_grounded(p,s) then return false,'dialogue_settling' end
 local owner,now=dialogue_owner(run,id)
 if owner~=p or p.dialogue~=d or now<t or now-p.latest.received>.15 or
    not flag_clear(field(p.entity,'human'),'IsInDialog') then return false,'dialogue_settling' end
 if not suppress_body(p,now) then return dialogue_abort(p,'body_hide_failed') end
 p.dialogue=nil
 return true,'released'
end
-- Terrain already reads the actual feet on the native game thread. Bind
-- one scan to this accepted pose, even while the timer is interpolating
-- towards it. Neither observation advances the follower or its lease.
function MineCome.GameplayMovementSceneryMode(run,entity,id,feet)
 local p=state.active;local pose=p and p.latest
 if not token(run) or not pose or type(pose.gliding)~='boolean' then return nil end
 local glide=pose.gliding
 local function current(position)
  local t=clock()
  return MineCome._gameplay_movement==state and state.active==p and p.run==run and p.latest==pose and p.sequence==pose.seq and
   not p.stopping and not p.terminal and not p.lifecycle and p.entity==entity and p.id==id and
   player==entity and field(player,'id')==id and distance(position,p.last_owned)<=.35 and
   t~=nil and t>=p.last_clock and t<p.deadline and t>=pose.received and t-pose.received<=LEASE and
   pose.gliding==glide and (not glide or p.flight==true and same_eye(p.eye_height,.4) and not pose.falling and
   not pose.riptide and not pose.minecart and not pose.horse and not pose.boat)
 end
 if current(feet) then
  local scan_z=glide and (pose.scan_z or pose.target.z) or nil
  if scan_z and math.abs(scan_z-feet.z)>3 then return nil end
  return glide,current,scan_z
 end
end
-- Spend a matching spin before the combat ray. The caller checks the same
-- ownership and pose age again immediately before the native damage setter.
function MineCome.GameplayMovementTakeRiptide(run,entity,id,origin)
 local p=state.active;local spin=p and p.spin
 if not token(run) or not spin or p.dialogue or not spin.poses or p.run~=run or p.entity~=entity or p.id~=id or
    not p.flight or not p.allow_perspective or not vector(origin) or safe(snapshot(),p)then return nil end
 for i=#spin.poses,1,-1 do
  local pose=spin.poses[i]
  if distance(origin,pose.feet)<=.1 then
   local function current()
    local t=clock()
    return state.active==p and p.spin==spin and not p.stopping and not p.lifecycle and
     player==entity and field(player,'id')==id and t~=nil and t>=p.last_clock and t<p.deadline and t>=pose.at and t-pose.at<=.3
   end
   if not current()then return nil end
   spin.poses=nil
   return current
  end
 end
end
-- Read-only combat view from the same owned player/eye model as block aiming.
-- Never expose the rendered third-person camera as the melee reach origin.
local function combat_view(p,s,origin,direction)
 local result={origin=copy(origin),direction=copy(direction),entity=s.entity,id=s.id}
 local pose=p.latest
 if pose and pose.gliding and p.flight and not p.lifecycle and same_eye(p.eye_height,.4)then
  local t=clock()
  if t and t>=pose.received and t-pose.received<=.1 then
   local eye={x=0,y=0,z=p.eye_height}
   result.glide_eye=plus(pose.target,eye)
   if pose.glide_from then
    result.previous_glide_eye=plus(pose.glide_from,eye)
    result.glide_stride=pose.glide_stride and t-pose.received<=.075
   end
  end
 end
 return result
end
function MineCome.GameplayMovementCombatView(run)
 local p=state.active;if not token(run) or not p or p.run~=run or p.stopping or p.dialogue or not p.allow_perspective then return nil end
 local s=snapshot();if safe(s,p) then return nil end
 if p.low_head then return nil end
 if p.standing_eye or p.low_calibration and p.camera_owned and p.eye_height then
  if not p.eye_height or not p.camera_owned then return nil end
  local view=admit_view(p,s,true)
  if not view or view.perspective~=p.requested_mode then return nil end
  return combat_view(p,s,view.eye,view.forward)
 end
 local direction=play_direction(p,s.head_direction);if not direction then return nil end
 return combat_view(p,s,camera_eye(s,p),direction)
end
-- A native frame may update the feet before its view. Check only along
-- the confirmed horizontal stride so vertical head bob or recoil does
-- not spend the first sample. A turn always takes priority. The 20 ms
-- window uses the original engine clock and never renews a view lease.
local function step_waiting(p,s,t,step)
 if step.seq~=p.sequence or t<step.at or t-step.at>=.020 or
    p.camera_owned or p.extended_look or p.requested_mode~=0 or
    distance(s.forward,step.forward)>.001 then return false end
 local a,b=p.segment.from,p.latest.target
 local dx,dy=b.x-a.x,b.y-a.y
 return (s.camera.x-step.camera.x)*dx+(s.camera.y-step.camera.y)*dy<=
     .005*math.sqrt(dx*dx+dy*dy)
end
function MineCome.GameplayMovementSample(run,seq,with_aim,start_pose)
 local p=state.active;if not token(run) or not p or p.run~=run then return false,'inactive' end
 if p.stopping then return false,'stopping' end
 if p.dialogue then return false,'dialogue_held' end
 if not finite(seq) or seq<1 or seq>1000000 or seq~=math.floor(seq) or seq<=p.view_sequence then return false,'view_sequence_invalid' end
 local s,t=snapshot(),clock();local reason=safe(s,p)
 if not t or t<p.last_clock or t>=p.deadline then reason='clock_or_deadline' end
 if reason then finish(p,reason);return false,reason end
 -- This is a latest-only channel. An earlier unready camera must not
 -- publish its aim over a newer sample that completed synchronously.
 local superseded=p.pending_view~=nil
 p.view_sequence=seq;p.pending_view=nil
 local request={seq=seq,with_aim=with_aim==true}
 local late=p.step_readback;p.step_readback=nil
 if request.with_aim and p.view_channel and not p.camera_owned and p.segment then
  if p.segment.leading==p.sequence and distance(s.position,p.segment.from)<.0001 then
   request.before_step=departure(p,s,t)
   if start_pose==p.sequence and not superseded then
    local observed,why=write_start(p,s,t)
    if why then finish(p,why);return false,why end
    if observed then
     p.paired_writes=(p.paired_writes or 0)+1
     s=observed
     if step_waiting(p,s,t,request.before_step) then
      -- A high frame rate can fit two timer ticks before the camera
      -- catches the write. Keep the original deadline for both.
      request.check_start=request.before_step
     else
      request.before_step=nil
      if sample_view(p,s,request) then
       p.paired_views=(p.paired_views or 0)+1
       return true,'sampled'
      end
      p.pending_view=request;return true,'camera_pending'
     end
    end
   end
  end
  if request.before_step or (late and step_waiting(p,s,t,late)) then
   if not request.before_step then request.check_start=late end
   p.pending_view=request;p.deferred_steps=(p.deferred_steps or 0)+1
   return true,'camera_pending'
  end
 end
 if sample_view(p,s,request) then return true,'sampled' end
 p.pending_view=request;return true,'camera_pending'
end
function MineCome_GameplayMovementTick(data)
 local p=consume(data);if not p then return false end
 local s,t=snapshot(p.dialogue),clock();local reason=safe(s,p,p.dialogue)
 if not t or t<p.last_clock then reason='clock_regressed'
 elseif t>=p.deadline then reason='session_expired'
 elseif p.latest and t-p.latest.received>LEASE then reason='source_lease_expired'
 elseif p.lifecycle and relocation_origin[p.lifecycle.phase] and not p.lifecycle.acked and t-p.lifecycle.created>2 then
  reason=p.lifecycle.phase=='arrive' and 'arrival_ack_expired' or 'respawn_ack_expired'
 elseif not p.latest and t-p.created>12 then reason='first_pose_timeout' end
 if reason then return finish(p,reason) end
 p.last_clock=t
 if p.dialogue then
  -- Reset may need a later callback before the dialogue can start.
  -- After handoff the timer observes only native player state and leases.
  if p.dialogue.releasing and not flag_clear(field(p.entity,'human'),'IsInDialog') then
   -- A new line began while the view was settling. Require a fresh pose
   -- and a new recovery interval after the final line.
   p.dialogue.releasing=nil
  end
  if p.camera_owned then
   local ok,why=release_camera(p,t);if not ok then return finish(p,why) end
  end
  if not arm(p,'tick','MineCome_GameplayMovementTick',1) then return finish(p,'tick_timer_failed') end
  return true
 end
 check_standing_eye(p,s,t)
 -- A separate request can arrive immediately after the first write.
 -- Retain one pre-write observation for this interval only.
 p.step_readback=nil
 local leading=p.pending_view and p.pending_view.before_step and p.pending_view
 if p.segment then
  if p.segment.leading==p.sequence and not p.pending_view then
   p.step_readback=departure(p,s,t)
  end
  p.segment.leading=nil
 end
 local after_step=s
 if p.pending_view and not leading then
  local check=p.pending_view.check_start
  if (not check or not step_waiting(p,s,t,check)) and sample_view(p,s,p.pending_view) then p.pending_view=nil end
 elseif p.allow_perspective and p.camera_owned then admit_view(p,s) end
 if p.latest then
  local target,f=position_at(p,t)
  local exact_lifecycle=f==1 and p.lifecycle and not p.lifecycle.acked
  if (exact_lifecycle and not matches_frozen(s.position,target)) or (not exact_lifecycle and distance(s.position,target)>.0001) then
   local observed=write_feet(p,target)
   if not observed then return finish(p,'position_write_failed') end
   if p.allow_perspective and not p.camera_owned and p.requested_mode==0 and not posed_eye(p) then
    if p.latest.first and (p.writes==0 or (p.lifecycle and relocation_origin[p.lifecycle.phase] and not p.lifecycle.acked and not p.resume_head))
       and distance(s.head_position,observed.position)>3 then
     p.resume_head={at=t,before=copy(s.head_position),offset=plus(s.camera,scale(s.position,-1))}
    elseif p.flight and p.segment.descend and observed.position.z<s.position.z then
     remember_drop(p,s,t)
    elseif p.lifecycle or observed.position.z>s.position.z+.0001 then
     p.drop_path=nil
    end
   end
   p.writes=p.writes+1;p.last_owned=copy(observed.position)
   if leading then after_step=observed end
  end
  if f==1 then p.applied=p.latest.seq end
  -- Publish only a completed segment and exact native readback, never a
  -- nearby interpolated position. Native numbers are already float32 here.
  if exact_lifecycle and matches_frozen(snapshot().position,p.lifecycle.target) then
   if not suppress_body(p,t) then return finish(p,'body_hide_failed') end
   if not emit(p,'lifecycle','applied',snapshot(),p.latest.seq) then return finish(p,'log_failed') end
   p.lifecycle.acked=true
  end
 end
 if leading then
  -- Never synthesize a camera from the new feet. An engine frame can
  -- expose the old camera after SetWorldPos. In that case use the next
  -- normal timer sample, with the original request and expiry.
  local before=leading.before_step;leading.before_step=nil
  if after_step~=s then
   local why=safe(after_step,p);if why then return finish(p,why) end
  end
  if not step_waiting(p,after_step,t,before) then
   if sample_view(p,after_step,leading) then
    p.pending_view=nil;p.same_tick_steps=(p.same_tick_steps or 0)+1
   end
  end
 end
 local ok,why=update_camera(p,t,s.head_direction);if not ok then return finish(p,why) end
 if not arm(p,'tick','MineCome_GameplayMovementTick',1) then return finish(p,'tick_timer_failed') end
 return true
end
function MineCome_GameplayMovementExpiry(data) local p=consume(data);if p then return finish(p,'session_expired') end return false end
function MineCome.GameplayMovementEnd(run)
 if not token(run) then return false,'invalid_run' end
 local p=state.active;if p and p.run==run then return finish(p,'explicit_stop'),'stopped' end
 if state.last and state.last.run==run then return true,'already_stopped' end
 return false,'inactive'
end
