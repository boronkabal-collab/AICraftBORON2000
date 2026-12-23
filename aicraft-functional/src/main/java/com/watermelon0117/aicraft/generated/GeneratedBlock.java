package com.watermelon0117.aicraft.generated;
import com.watermelon0117.aicraft.abilities.GeneratedDesign;
import com.watermelon0117.aicraft.init.*;
import net.minecraft.core.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;
import java.util.*;
public class GeneratedBlock extends Block implements EntityBlock {
    public GeneratedBlock(Properties p){super(p);}
    public static InteractionResult place(UseOnContext c){var stack=c.getItemInHand();if(!GeneratedDesign.isBlock(stack)||c.getPlayer()==null)return InteractionResult.PASS;
        var level=c.getLevel();var placement=new net.minecraft.world.item.context.BlockPlaceContext(c);BlockPos pos=placement.getClickedPos();
        if(!level.getWorldBorder().isWithinBounds(pos)||!level.getBlockState(pos).canBeReplaced(placement)||!c.getPlayer().mayUseItemAt(pos,c.getClickedFace(),stack))return InteractionResult.FAIL;
        var design=GeneratedDesign.read(stack);VoxelShape shape=shape(design,false,c.getPlayer().getDirection().get2DDataValue());if(!level.isUnobstructed(null,shape.move(pos.getX(),pos.getY(),pos.getZ())))return InteractionResult.FAIL;
        if(!level.isClientSide){if(!level.setBlock(pos,BlockInit.GENERATED_BLOCK.get().defaultBlockState(),3))return InteractionResult.FAIL;
            if(level.getBlockEntity(pos) instanceof GeneratedBlockEntity be)be.initialize(stack,c.getPlayer());if(!c.getPlayer().hasInfiniteMaterials())stack.shrink(1);}
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
    public static VoxelShape shape(GeneratedDesign d){return shape(d,false,0);}
    public static VoxelShape shape(GeneratedDesign d,boolean open,int facing){if(d==null||d.parts==null||d.parts.isEmpty())return Shapes.block();VoxelShape s=Shapes.empty();for(var p:d.parts){double[] b=partBounds(p,open,facing);s=Shapes.or(s,Shapes.box(b[0],b[1],b[2],b[3],b[4],b[5]));}return s;}
    public static double[] partBounds(GeneratedDesign.Part p,boolean open,int facing){double x=p.x0,z=p.z0,X=p.x1,Z=p.z1;
        if(open&&p.moving){double old=x;x=z;z=1-X;X=Z;Z=1-old;}
        for(int i=0;i<Math.floorMod(facing,4);i++){double oldx=x,oldz=z,oldX=X,oldZ=Z;x=1-oldZ;z=oldx;X=1-oldz;Z=oldX;}
        return new double[]{x,p.y0,z,X,p.y1,Z};}
    @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext c){return level.getBlockEntity(pos) instanceof GeneratedBlockEntity be?shape(GeneratedDesign.read(be.blueprint),be.memory.getBoolean("open"),be.memory.getInt("facing")):Shapes.block();}
    @Override protected RenderShape getRenderShape(BlockState s){return RenderShape.ENTITYBLOCK_ANIMATED;}
    @Override public BlockEntity newBlockEntity(BlockPos p,BlockState s){return new GeneratedBlockEntity(p,s);}
    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level l,BlockState s,BlockEntityType<T> t){return !l.isClientSide&&t==BlockEntityInit.GENERATED_BE.get()?(level,pos,state,be)->((GeneratedBlockEntity)be).tick():null;}
    @Override protected InteractionResult useWithoutItem(BlockState s,Level l,BlockPos pos,Player p,BlockHitResult hit){if(l.getBlockEntity(pos) instanceof GeneratedBlockEntity be){if(!l.isClientSide){be.fire("use",p,null);String status=be.status();if(!status.isBlank())p.displayClientMessage(net.minecraft.network.chat.Component.literal(status),true);}return InteractionResult.sidedSuccess(l.isClientSide);}return InteractionResult.PASS;}
    @Override protected boolean isSignalSource(BlockState s){return true;}
    @Override protected int getSignal(BlockState s,BlockGetter l,BlockPos p,Direction d){return l.getBlockEntity(p) instanceof GeneratedBlockEntity be?be.signal:0;}
    @Override protected java.util.List<net.minecraft.world.item.ItemStack> getDrops(BlockState s,net.minecraft.world.level.storage.loot.LootParams.Builder b){var be=b.getOptionalParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY);return be instanceof GeneratedBlockEntity g&&!g.blueprint.isEmpty()?List.of(g.blueprint.copyWithCount(1)):List.of();}
}
