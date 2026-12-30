package dev.minecome.hud;

import dev.minecome.gameplay.GameplayChunks;
import dev.minecome.gameplay.GameplayActorEntity;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.VertexSorter;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayBlocksPalette;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.block.BlockRenderType;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.CampfireBlockEntity;
import net.minecraft.block.entity.EnchantingTableBlockEntity;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.entity.EnderChestBlockEntity;
import net.minecraft.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.block.entity.BedBlockEntity;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.block.entity.PistonBlockEntity;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.BedBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.render.block.BlockModelRenderer;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.OverlayVertexConsumer;
import net.minecraft.client.render.model.ModelLoader;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.model.BasicBakedModel;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.vehicle.VehicleEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import net.minecraft.util.shape.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import java.util.Map;
import java.util.List;

/** Draws owned blocks, tracked entities and the local player with Minecraft's actual models.
 * Inspected Yarn1.21.1+build.3: BlockRenderManager.renderBlock delegates to the
 * world BlockModelRenderer with the state's position-dependent rendering seed;
 * WorldRenderer.render prepares client light updates before rendering layers.
 * Source inspection: runtime/evidence/world-blocks-source-20261106.
 * Host camera basis/FOV replace Minecraft camera bob and player-eye offsets.
 * The captured heightfield occludes blocks here; the native compositor also
 * compares this world layer against matching KCD2 scene depth.
 */
public final class GameplayWorldRenderer {
    private GameplayWorldRenderer(){}
    /** Results name submitted geometry; depth can hide its pixels. */
    public record Result(int blocks,BlockPos outlined,int miningStage,int terrainOccluders,boolean playerRendered,
                         int droppedItems,List<GameplayDroppedItemRenderer.Item> droppedItemDetails,
                         int projectiles,List<GameplayProjectileRenderer.Projectile> projectileDetails,
                         int tnt,List<GameplayTntRenderer.Tnt> tntDetails,GameplayParticles.Counts particles,int sideDraws,int sideCulled,int enchantingBooks,int experienceOrbs,int fallingAnvils,int fallingGranular,
                         int mobs,List<GameplayMobRenderer.Mob> mobDetails,List<GameplayVehicleRenderer.Vehicle> vehicleDetails,int decorations,List<Integer> burningTokens){
        public Result{burningTokens=List.copyOf(burningTokens);droppedItemDetails=List.copyOf(droppedItemDetails);projectileDetails=List.copyOf(projectileDetails);tntDetails=List.copyOf(tntDetails);mobDetails=List.copyOf(mobDetails);vehicleDetails=List.copyOf(vehicleDetails);}
    }
    private static final Result EMPTY=new Result(0,null,-1,0,false,0,List.of(),0,List.of(),0,List.of(),GameplayParticles.Counts.EMPTY,0,0,0,0,0,0,0,List.of(),List.of(),0,List.of());
    public record View(Vec3d origin,Vec3d forward,Vec3d up,double verticalFovRadians) {
        public View {
            if(!finite(origin)||!finite(forward)||!finite(up)||
                Math.abs(forward.lengthSquared()-1)>.01||Math.abs(up.lengthSquared()-1)>.05||
                Math.abs(forward.dotProduct(up))>.05||!Double.isFinite(verticalFovRadians)||
                verticalFovRadians<=.05||verticalFovRadians>=Math.PI-.05)
                throw new IllegalArgumentException("Invalid world rendering camera");
        }
        private static boolean finite(Vec3d v){return v!=null&&Double.isFinite(v.x)&&Double.isFinite(v.y)&&Double.isFinite(v.z);}
    }

    static Result render(Camera camera,float tickDelta,View view,Map<BlockPos,BlockState> blocks,BlockHitResult hover,int miningStage,GroundSurface surface,List<GameplayBlockViews.Tile> tiles,
                         GameplayBlockPass<BlockState> pass,boolean isolateTnt){
        boolean surround=tiles!=null&&!tiles.isEmpty();
        RenderSystem.assertOnRenderThread();
        if(view==null)return EMPTY;
        var client=MinecraftClient.getInstance();
        if(client.world==null||client.player==null||client.getOverlay()!=null)return EMPTY;
        int active=GameplayRenderEntities.active(client.world);
        List<MobEntity> candidates=(active&GameplayRenderEntities.MOB)==0?List.of():
                GameplayMobRenderer.collect(client,view.origin(),surface);
        if(candidates.isEmpty())active&=~GameplayRenderEntities.MOB;
        List<VehicleEntity> vehicleCandidates=(active&GameplayRenderEntities.VEHICLE)==0?List.of():
                GameplayVehicleRenderer.collect(client,view.origin(),surface);
        if(vehicleCandidates.isEmpty())active&=~GameplayRenderEntities.VEHICLE;
        var displays=(active&GameplayRenderEntities.DISPLAY)==0?List.<net.minecraft.entity.Entity>of():
                GameplayDisplayRenderer.collect(client,view.origin(),surface);
        if(displays.isEmpty())active&=~GameplayRenderEntities.DISPLAY;
        var effects=isolateTnt?null:GameplayParticles.active(client);
        var fires=GameplayRenderEntities.burning(client.world,view.origin());
        boolean firstPerson=client.options.getPerspective().isFirstPerson();
        // Streamed terrain only occludes submitted models. Fixed surfaces
        // also support an independent depth-only pass with no colour at all.
        if(firstPerson&&active==0&&fires.isEmpty()&&effects==null&&blocks.isEmpty()&&surface instanceof dev.minecome.terrain.GameplayTerrain){
            GameplayWorldLayers.clearEmptyDepth();
            GameplayRenderEntities.emptyWorld();
            return EMPTY;
        }
        int radius=firstPerson&&active==0&&fires.isEmpty()&&effects==null&&surface instanceof dev.minecome.terrain.GameplayTerrain
                ?GameplayTerrainDepth.blockRadius(view.origin(),blocks.keySet()):GameplayTerrainDepth.MAX_RADIUS;
        var framebuffer=client.getFramebuffer();
        if(framebuffer.textureWidth<=0||framebuffer.textureHeight<=0)return EMPTY;
        var projection=new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting=RenderSystem.getVertexSorting();
        float lineWidth=RenderSystem.getShaderLineWidth();
        int blendSourceRgb=GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB),blendDestinationRgb=GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int blendSourceAlpha=GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA),blendDestinationAlpha=GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        var modelView=RenderSystem.getModelViewStack();
        var vertices=client.getBufferBuilders().getEntityVertexConsumers();
        var translucent=new GameplayTranslucentRenderer();
        // A model spanning multiple panels still counts once in the receipt.
        // A reload may change the baked model without changing the BlockState.
        // Share the shape check only across panels of this one frame.
        pass.begin(blocks,OPAQUE,state->{
            var model=client.getBlockRenderManager().getModel(state);
            return model.getClass()==BasicBakedModel.class&&model.getQuads(state,null,Random.create()).isEmpty();
        });
        int[] viewport=null;
        if(surround){viewport=new int[4];GL11.glGetIntegerv(GL11.GL_VIEWPORT,viewport);}
        // All model/layer calls remain on Minecraft's render thread. The ordinary
        // world pass is suppressed; only owned models share these buffers.
        GameplayHandRenderState.begin(camera,tickDelta);
        modelView.pushMatrix();
        try {
            modelView.identity();RenderSystem.applyModelViewMatrix();
            // Yarn 1.21.1+build.3 SectionBuilder.build (46,419) shares the
            // thread-local AO and light samples across adjacent block draws.
            // These panels use one world snapshot. Never cache across frames.
            boolean cacheLighting=blocks.size()>1;
            int rendered,terrainOccluders;
            MatrixStack matrices;
            if(cacheLighting)BlockModelRenderer.enableBrightnessCache();
            try {
                if(surround){
                    // All six views share one position, lighting update, world
                    // snapshot and readback. These five tiles contain blocks only.
                    for(int column=0;column<tiles.size();column++){
                        var tile=tiles.get(column);var face=tile.face();
                        var planes=tile.planes();
                        // A near-plane crossing conservatively packs a full face.
                        // Leave empty children clear without renumbering the strip.
                        boolean occupied=false;
                        for(int i=pass.next(0);i<pass.size();i=pass.next(i+1)){
                            var entry=pass.entry(i);
                            if(GameplayBlockViews.visible(planes,entry.getKey(),view.origin(),entry.getValue())){occupied=true;break;}
                        }
                        if(!occupied)continue;
                        RenderSystem.viewport(column*256,0,256,160);
                        RenderSystem.setProjectionMatrix(new Matrix4f().setFrustum(tile.x(tile.left()),tile.x(tile.right()),
                                tile.y(tile.bottom()),tile.y(tile.top()),.05f,512f),VertexSorter.BY_DISTANCE);
                        var side=rotation(face.forward(),face.up());
                        GameplayTerrainDepth.render(side,view.origin(),surface,planes,radius);
                        pass.draws+=drawBlocks(client,view.origin(),side,planes,pass,translucent,true,tickDelta);
                        vertices.draw();
                        pass.draws+=translucent.draw(client,view.origin(),side,pass);
                    }
                    RenderSystem.viewport(0,160,1280,560);
                }
                // The normal lens keeps all 720 rows when no side panels are needed.
                // HUD and hands are later rendered at the original 1280 by 720.
                RenderSystem.setProjectionMatrix(new Matrix4f().setPerspective((float)view.verticalFovRadians(),
                    (float)framebuffer.textureWidth/framebuffer.textureHeight,.05f,512f),VertexSorter.BY_DISTANCE);
                matrices=rotation(view.forward(),view.up());
                var mainPlanes=tiles==null?null:GameplayBlockViews.primary(view).planes();
                terrainOccluders=GameplayTerrainDepth.render(matrices,view.origin(),surface,mainPlanes,radius);
                rendered=drawBlocks(client,view.origin(),matrices,mainPlanes,pass,translucent,false,tickDelta);
            } finally {
                if(cacheLighting)BlockModelRenderer.disableBrightnessCache();
            }
            var mobs=GameplayMobRenderer.render(client,candidates,tickDelta,view.origin(),surface,matrices,vertices);
            var burningTokens=drawActorFire(client,fires,tickDelta,view.origin(),surface,matrices,vertices);
            List<GameplayVehicleRenderer.Vehicle> vehicles=vehicleCandidates.isEmpty()?List.of():
                    GameplayVehicleRenderer.render(client,vehicleCandidates,tickDelta,view.origin(),surface,matrices,vertices);
            int decorations=displays.isEmpty()?0:
                    GameplayDisplayRenderer.render(client,displays,tickDelta,view.origin(),matrices,vertices);
            int experienceOrbs=(active&GameplayRenderEntities.ORB)==0?0:GameplayExperienceOrbs.render(client,tickDelta,view.origin(),surface,matrices,vertices);
            List<GameplayDroppedItemRenderer.Item> droppedItems=(active&GameplayRenderEntities.ITEM)==0?List.of():GameplayDroppedItemRenderer.render(tickDelta,view.origin(),surface,matrices,vertices);
            List<GameplayProjectileRenderer.Projectile> projectiles=(active&GameplayRenderEntities.ARROW)==0?List.of():GameplayProjectileRenderer.render(tickDelta,view.origin(),surface,matrices,vertices);
            List<GameplayTntRenderer.Tnt> tnt=(active&GameplayRenderEntities.TNT)==0?List.of():GameplayTntRenderer.render(tickDelta,view.origin(),surface,matrices,vertices);
            var falling=(active&GameplayRenderEntities.FALLING)==0?NO_FALLING:drawFallingBlocks(client,tickDelta,view.origin(),surface,matrices,vertices);
            boolean playerRendered=GameplayPlayerRenderer.render(tickDelta,view.origin(),matrices,vertices);
            vertices.draw();
            var particles=GameplayParticles.draw(client,effects,view,matrices,tickDelta);
            rendered+=translucent.draw(client,view.origin(),matrices,pass);
            if(surround)rendered=pass.unique();
            int damage=-1;
            BlockPos outlined=null;
            if(hover!=null&&hover.getType()==HitResult.Type.BLOCK&&client.currentScreen==null&&!client.options.hudHidden&&
                !MinecraftClient.isFabulousGraphicsOrBetter()){
                var pos=hover.getBlockPos();var state=blocks.get(pos);
                if(state!=null&&state.getRenderType()!=BlockRenderType.INVISIBLE&&GameplayChunks.loaded(client.world,pos)&&
                    client.world.getBlockState(pos)==state&&GameplayBlocksPalette.supportsState(GameplayBlocks.stateName(state))){
                    var shape=state.getOutlineShape(client.world,pos,ShapeContext.of(client.player));
                    if(!shape.isEmpty()){
                        // Same camera and depth buffer as the owned models above. This
                        // receives the controller's admitted eye hit in all perspectives,
                        // never an independent ray from the displaced rendering camera.
                        // Two narrow strokes stay legible on both dark log ends and
                        // sunlit stone. Scale once in guest pixels before reprojection.
                        double x=pos.getX()-view.origin().x,y=pos.getY()-view.origin().y,z=pos.getZ()-view.origin().z;
                        if(miningStage>=0&&miningStage<ModelLoader.BLOCK_DESTRUCTION_RENDER_LAYERS.size()&&
                                state.getRenderType()==BlockRenderType.MODEL){
                            drawDamage(client,matrices,state,pos,miningStage,x,y,z);
                            damage=miningStage;
                        }
                        float scale=Math.max(1f,framebuffer.textureWidth/1280f);
                        drawOutline(matrices,shape,x,y,z,4.0f*scale,0f,.88f);
                        // The two line widths interpolate slightly different
                        // depths on sloped edges. Bring the core forward less
                        // than half a millimetre at reach, about half the
                        // vanilla view offset. Uniform scaling about the eye
                        // keeps the same projected endpoints and depth test.
                        matrices.push();
                        try{
                            matrices.scale(.9999f,.9999f,.9999f);
                            drawOutline(matrices,shape,x,y,z,1.8f*scale,1f,.92f);
                        }finally{matrices.pop();}
                        outlined=pos.toImmutable();
                    }
                }
            }
            return new Result(rendered,outlined,damage,terrainOccluders,playerRendered,droppedItems.size(),droppedItems,projectiles.size(),projectiles,tnt.size(),tnt,particles,
                    pass.draws,pass.culled,pass.books,experienceOrbs,falling.anvils(),falling.granular(),mobs.size(),mobs,vehicles,decorations,burningTokens);
        } finally {
            if(viewport!=null)RenderSystem.viewport(viewport[0],viewport[1],viewport[2],viewport[3]);
            modelView.popMatrix();RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(projection,sorting);
            RenderSystem.lineWidth(lineWidth);
            GameplayHandRenderState.end();
            RenderSystem.blendFuncSeparate(blendSourceRgb,blendDestinationRgb,blendSourceAlpha,blendDestinationAlpha);
        }
    }

    private record Falling(int anvils,int granular){}
    private static final Falling NO_FALLING=new Falling(0,0);
    /** Yarn 1.21.1+build.3 FallingBlockEntityRenderer.render draws the model
     * relative to the entity base and suppresses an already landed block.
     * Match both network ID and UUID without a per-frame world scan. */
    private static Falling drawFallingBlocks(MinecraftClient client,float delta,Vec3d origin,GroundSurface surface,
                                          MatrixStack matrices,net.minecraft.client.render.VertexConsumerProvider vertices){
        var owner=GameplaySession.gravity();
        if(owner==null||surface==null||!Float.isFinite(delta))return NO_FALLING;
        int anvils=0,granular=0;
        for(var tracked:owner.visible()){
            if(!(client.world.getEntityById(tracked.id()) instanceof net.minecraft.entity.FallingBlockEntity entity)||
                    !entity.getUuid().equals(tracked.uuid())||entity.isInvisible()||entity.isRemoved()||
                    !GameplayChunks.loaded(client.world,entity.getBlockPos())||client.world.getBlockState(entity.getBlockPos())==entity.getBlockState()||
                    !GameplayBlocks.falling(entity.getBlockState())||
                    GameplayBlocks.granular(entity.getBlockState())!=tracked.granular())continue;
            var p=new Vec3d(MathHelper.lerp(delta,entity.lastRenderX,entity.getX()),
                MathHelper.lerp(delta,entity.lastRenderY,entity.getY()),MathHelper.lerp(delta,entity.lastRenderZ,entity.getZ()));
            if(!View.finite(p)||p.squaredDistanceTo(origin)>64*64||!surface.containsFeet(p.x,p.z,0))continue;
            var dispatcher=client.getEntityRenderDispatcher();
            matrices.push();
            try{
                matrices.translate(p.x-origin.x,p.y-origin.y,p.z-origin.z);
                dispatcher.getRenderer(entity).render(entity,0,delta,matrices,vertices,dispatcher.getLight(entity,delta));
                if(tracked.granular())granular++;else anvils++;
            }finally{matrices.pop();}
        }
        if(granular+anvils==0)return NO_FALLING;
        owner.rendered(anvils>0,granular>0);
        return new Falling(anvils,granular);
    }
    // Native bounds include arms and equipment. Vanilla renderFire uses
    // width for all three axes (20..37). Limit the visual to a player's
    // width around the actual feet, leaving the full collision box intact.
    private static List<Integer> drawActorFire(MinecraftClient client,List<GameplayActorEntity> actors,
            float delta,Vec3d origin,GroundSurface surface,MatrixStack matrices,
            net.minecraft.client.render.VertexConsumerProvider vertices){
        if(actors.isEmpty()||!Float.isFinite(delta))return List.of();
        var dispatcher=client.getEntityRenderDispatcher();
        var tokens=new java.util.ArrayList<Integer>(actors.size());
        for(var actor:actors){
            if(actor.getWorld()!=client.world||actor.isRemoved()||!actor.renderApprovedFire()||
                    !GameplayChunks.loaded(client.world,actor.getBlockPos()))continue;
            double x=MathHelper.lerp(delta,actor.lastRenderX,actor.getX());
            double y=MathHelper.lerp(delta,actor.lastRenderY,actor.getY());
            double z=MathHelper.lerp(delta,actor.lastRenderZ,actor.getZ());
            if(!(origin.squaredDistanceTo(x,y,z)<=48*48)||!surface.containsFeet(x,z,.001))continue;
            float width=actor.getWidth();
            if(!Float.isFinite(width)||width<=0)continue;
            float scale=Math.min(1f,net.minecraft.entity.EntityType.PLAYER.getWidth()/width);
            matrices.push();
            try{
                matrices.translate(x-origin.x,y-origin.y,z-origin.z);
                matrices.scale(scale,scale,scale);
                if(GameplayEntityFire.draw(dispatcher,actor,matrices,vertices))tokens.add(actor.token());
            }finally{matrices.pop();}
        }
        return tokens;
    }
    private static MatrixStack rotation(Vec3d f,Vec3d u){
        var rotation=new Matrix4f().setLookAt(0,0,0,(float)f.x,(float)f.y,(float)f.z,(float)u.x,(float)u.y,(float)u.z);
        var matrices=new MatrixStack();matrices.multiply(new Quaternionf().setFromNormalized(rotation));
        return matrices;
    }
    // Yarn 1.21.1+build.3 BasicBakedModel.getQuads (0..24) returns fixed
    // face lists. Weighted, custom and offset models retain the wider bounds.
    // Inspected Yarn 1.21.1+build.3 Block.shouldDrawSide and
    // BlockModelRenderer.render: the six directional quads of a solid cube
    // are culled against full opaque faces. Never skip unculled quads,
    // block entities, offset or shaped models, even in a sealed build.
    private static final java.util.function.Predicate<BlockState> OPAQUE=state->
            !state.hasBlockEntity()&&!state.hasModelOffset()&&GameplayBlockViews.plainCube(state)&&
            state.isOpaqueFullCube(net.minecraft.world.EmptyBlockView.INSTANCE,BlockPos.ORIGIN);
    private static boolean fitsCube(MinecraftClient client,BlockState state,Random random){
        if(!GameplayBlockViews.plainCube(state)||state.hasModelOffset())return false;
        var model=client.getBlockRenderManager().getModel(state);
        if(model.getClass()!=BasicBakedModel.class)return false;
        for(var quad:model.getQuads(state,null,random))
            if(!GameplayBlockViews.insideCube(quad.getVertexData()))return false;
        for(var face:Direction.values())for(var quad:model.getQuads(state,face,random))
            if(!GameplayBlockViews.insideCube(quad.getVertexData()))return false;
        return true;
    }
    private static int drawBlocks(MinecraftClient client,Vec3d origin,MatrixStack matrices,
                                  Vec3d[] planes,GameplayBlockPass<BlockState> pass,GameplayTranslucentRenderer translucent,
                                  boolean side,float tickDelta){
        var vertices=client.getBufferBuilders().getEntityVertexConsumers();
        RenderLayer lavaLayer=null;
        var random=Random.create();int rendered=0;
        for(int i=pass.next(0);i<pass.size();i=pass.next(i+1)){
            var entry=pass.entry(i);
            var pos=entry.getKey();var state=entry.getValue();
            if(planes!=null&&!GameplayBlockViews.visible(planes,pos,origin,state))continue;
            // HudRenderHooks.beforeWorld takes a freshly validated snapshot
            // and draws all panels synchronously on this client thread. The
            // snapshot already checked both the loaded chunk and the exact
            // state. No tick or packet processing between the panel's layers.
            if(state==null)continue;
            // Yarn 1.21.1+build.3 FluidBlock.getRenderType returns INVISIBLE.
            // RenderLayers.getFluidLayer (0..25) and method_23681 (0..22)
            // put source and flowing lava on the solid layer. Both the main
            // view and the side panels need its depth before transparency.
            var fluid=state.getFluidState();
            if(!fluid.isEmpty()){
                if(side&&!GameplayBlockViews.visible(planes,pos,origin,true)){
                    pass.culled++;
                    continue;
                }
                if(state.isOf(Blocks.LAVA)){
                    if(lavaLayer==null)lavaLayer=RenderLayers.getFluidLayer(fluid);
                    if(translucent.renderFluid(client,origin,matrices.peek(),vertices.getBuffer(lavaLayer),pos,state,fluid)){
                        pass.first(i);rendered++;
                    }
                    continue;
                }
                // A waterlogged shape needs its model as well as any
                // exposed faces of the water in the final translucent pass.
                translucent.queueWater(i);
                if(state.isOf(Blocks.WATER))continue;
            }
            boolean chest=state.getBlock() instanceof ChestBlock,bed=state.getBlock() instanceof BedBlock;
            boolean ender=state.isOf(Blocks.ENDER_CHEST),shulker=state.getBlock() instanceof ShulkerBoxBlock;
            boolean sign=state.getBlock() instanceof net.minecraft.block.AbstractSignBlock;
            boolean entityModel=chest||bed||ender||shulker||sign;
            boolean moving=state.isOf(Blocks.MOVING_PISTON);
            if(!entityModel&&!moving&&state.getRenderType()!=BlockRenderType.MODEL)continue;
            // Only side tiles contain blocks alone. Keep the original terrain
            // coverage and main pass (including the independent outline).
            if(side&&!moving&&!shulker&&!GameplayBlockViews.visible(planes,pos,origin,true)&&
                    pass.cubes.computeIfAbsent(state,key->fitsCube(client,key,random))){
                pass.culled++;
                continue;
            }
            // All stained glass, including waterlogged panes, must share
            // the panel's final distance-sorted pass with water. Drawing
            // it before opaque objects behind it would write depth too soon.
            var layer=chest||bed||moving||sign?null:RenderLayers.getBlockLayer(state);
            if(layer==RenderLayer.getTranslucent()){
                translucent.queueModel(i);
                continue;
            }
            matrices.push();
            try {
                matrices.translate(pos.getX()-origin.x,pos.getY()-origin.y,pos.getZ()-origin.z);
                if(moving){
                    // Yarn 1.21.1+build.3 PistonBlockEntityRenderer.render
                    // (13..343) supplies the payload, moving head and retracting
                    // base at the vanilla tick interpolation. It disables its
                    // brightness cache before returning. Restore our outer pass.
                    if(client.world.getBlockEntity(pos) instanceof PistonBlockEntity piston&&
                            drawEntity(client,piston,state,origin,matrices,tickDelta)){
                        if(pass.size()>1)BlockModelRenderer.enableBrightnessCache();
                        pass.first(i);
                        rendered++;
                    }
                    continue;
                }
                if(entityModel){
                    // Yarn 1.21.1+build.3 BedBlockEntityRenderer.render
                    // selects the colored head or foot from the world state.
                    // ChestBlockEntityRenderer also draws Ender chests.
                    // ShulkerBoxBlockEntityRenderer uses the real box colour,
                    // orientation and lid animation, including its extended lid.
                    var entity=client.world.getBlockEntity(pos);
                    // Yarn 1.21.1+build.3 SignBlockEntityRenderer.render draws
                    // the wood, both text faces, dye and glowing glyphs.
                    if((sign&&entity instanceof SignBlockEntity||chest&&entity instanceof ChestBlockEntity||bed&&entity instanceof BedBlockEntity||
                        ender&&entity instanceof EnderChestBlockEntity||shulker&&entity instanceof ShulkerBoxBlockEntity)&&
                            drawEntity(client,entity,state,origin,matrices,tickDelta)){
                        pass.first(i);
                        rendered++;
                    }
                    continue;
                }
                client.getBlockRenderManager().renderBlock(state,pos,client.world,matrices,
                    vertices.getBuffer(layer),true,random);
                // CampfireBlockEntityRenderer.render supplies each occupied
                // cooking slot using the block facing and vanilla item model.
                if((state.isOf(Blocks.CAMPFIRE)||state.isOf(Blocks.SOUL_CAMPFIRE))&&
                        client.world.getBlockEntity(pos) instanceof CampfireBlockEntity fire)
                    drawEntity(client,fire,state,origin,matrices,tickDelta);
                boolean first=pass.first(i);
                if(state.isOf(Blocks.ENCHANTING_TABLE)&&drawBook(client,pos,state,origin,matrices,tickDelta)&&first)
                    pass.books++;
                rendered++;
            } finally {matrices.pop();}
        }
        // Immediate.draw(layer) (0..24) flushes only a pending buffer.
        // Resolve lava depth before the main pass can blend an entity.
        // Side panels already flush all their buffers at this point.
        if(!side&&lavaLayer!=null)vertices.draw(lavaLayer);
        return rendered;
    }

    // Yarn 1.21.1+build.3 EnchantingTableBlock.getRenderType supplies the
    // MODEL base only. EnchantingTableBlockEntityRenderer.render (0..249)
    // interpolates the client ticker and supplies the book layer. Follow
    // BlockEntityRenderDispatcher.render (0..70, 0..45) with the KCD eye
    // for distance checks, as the hidden client camera can be elsewhere.
    private static boolean drawBook(MinecraftClient client,BlockPos pos,BlockState state,Vec3d origin,
                                    MatrixStack matrices,float tickDelta){
        return client.world.getBlockEntity(pos) instanceof EnchantingTableBlockEntity table&&
                drawEntity(client,table,state,origin,matrices,tickDelta);
    }
    private static <T extends net.minecraft.block.entity.BlockEntity> boolean drawEntity(
            MinecraftClient client,T entity,BlockState state,Vec3d origin,MatrixStack matrices,float tickDelta){
        if(entity.isRemoved()||entity.getWorld()!=client.world||entity.getCachedState()!=state)return false;
        var renderer=client.getBlockEntityRenderDispatcher().get(entity);
        if(renderer==null||!renderer.isInRenderDistance(entity,origin))return false;
        renderer.render(entity,tickDelta,matrices,client.getBufferBuilders().getEntityVertexConsumers(),
                WorldRenderer.getLightmapCoordinates(client.world,entity.getPos()),OverlayTexture.DEFAULT_UV);
        return true;
    }

    // Yarn 1.21.1+build.3 WorldRenderer.render 1818..1928 and
    // BlockRenderManager.renderDamage 1..51. Keep the real translated
    // model, face culling, UV projection and vanilla destruction layer.
    private static void drawDamage(MinecraftClient client,MatrixStack matrices,BlockState state,BlockPos pos,
                                   int stage,double x,double y,double z){
        var layer=ModelLoader.BLOCK_DESTRUCTION_RENDER_LAYERS.get(stage);
        var effects=client.getBufferBuilders().getEffectVertexConsumers();
        matrices.push();
        try{
            matrices.translate(x,y,z);
            var overlay=new OverlayVertexConsumer(effects.getBuffer(layer),matrices.peek(),1f);
            client.getBlockRenderManager().renderDamage(state,pos,client.world,matrices,overlay);
            effects.draw(layer);
        }finally{matrices.pop();}
    }

    /** Pinned Yarn1.21.1+build.3 WorldRenderer.drawBlockOutline uses the private
     * drawCuboidShapeOutline and method_3278 edge consumer. Match that edge loop:
     * the public drawShapeOutline debug helper splits boxes and adds internal seams.
     * Inspected bytecode: runtime/evidence/block-outline-source-20261106/WorldRenderer.txt.
     */
    private static void drawOutline(MatrixStack matrices,VoxelShape shape,double x,double y,double z,float width,float tone,float alpha){
        // RenderLayer.getLines() installs its own window-dependent width.
        // Follow RenderLayer.draw(BuiltBuffer) offsets 0..12, overriding only
        // that width after startDrawing. Keep vanilla view offset and LEQUAL.
        var layer=RenderLayer.getLines();
        var vertices=Tessellator.getInstance().begin(layer.getDrawMode(),layer.getVertexFormat());
        var entry=matrices.peek();
        shape.forEachEdge((x1,y1,z1,x2,y2,z2)->{
            float dx=(float)(x2-x1),dy=(float)(y2-y1),dz=(float)(z2-z1);
            float length=MathHelper.sqrt(dx*dx+dy*dy+dz*dz);dx/=length;dy/=length;dz/=length;
            vertices.vertex(entry,(float)(x1+x),(float)(y1+y),(float)(z1+z)).color(tone,tone,tone,alpha).normal(entry,dx,dy,dz);
            vertices.vertex(entry,(float)(x2+x),(float)(y2+y),(float)(z2+z)).color(tone,tone,tone,alpha).normal(entry,dx,dy,dz);
        });
        var stroke=vertices.endNullable();
        if(stroke==null)return;
        layer.startDrawing();
        try{
            RenderSystem.lineWidth(width);
            BufferRenderer.drawWithGlobalProgram(stroke);
        }finally{
            layer.endDrawing();
        }
    }
}
