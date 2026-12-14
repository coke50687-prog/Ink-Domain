package ink.domain;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;

public final class InkFanItem extends Item {
    public InkFanItem() { super(new Properties().stacksTo(1).rarity(Rarity.RARE)); }

    public static boolean open(ItemStack stack) {
        return stack.hasTag() && stack.getTag().getBoolean("DomainActive");
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer sp && !sp.getCooldowns().isOnCooldown(this))
            DomainManager.toggle(sp, stack);
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity holder, int slot, boolean selected) {
        if (!level.isClientSide && open(stack) && !DomainManager.bound(holder, stack))
            DomainManager.clear(stack);
    }

    @Override
    public boolean onDroppedByPlayer(ItemStack stack, Player player) {
        if (player instanceof ServerPlayer sp && open(stack)) {
            DomainManager.stop(sp);
            DomainManager.clear(stack);
        }
        return true;
    }
}
