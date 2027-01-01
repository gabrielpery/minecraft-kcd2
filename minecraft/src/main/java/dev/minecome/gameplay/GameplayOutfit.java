package dev.minecome.gameplay;

import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ArmorItem;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;

/** Server-thread snapshot. Only the four decimal digits leave Minecraft. */
final class GameplayOutfit {
    private GameplayOutfit(){}

    static int read(ServerPlayerEntity player){
        return pack(piece(player,EquipmentSlot.HEAD),piece(player,EquipmentSlot.CHEST),
                piece(player,EquipmentSlot.LEGS),piece(player,EquipmentSlot.FEET));
    }

    private static int piece(ServerPlayerEntity player,EquipmentSlot slot){
        var stack=player.getEquippedStack(slot);
        if(stack.isEmpty()||!(stack.getItem() instanceof ArmorItem armor)||armor.getSlotType()!=slot||
                !"minecraft".equals(Registries.ITEM.getId(armor).getNamespace()))return 0;
        // ArmorItem owns the material. Trims, dye and custom names do not change it.
        var key=armor.getMaterial().getKey().orElse(null);
        if(key==null||!"minecraft".equals(key.getValue().getNamespace()))return 0;
        return digit(key.getValue().getPath(),slot==EquipmentSlot.HEAD,stack.getDamage(),stack.getMaxDamage());
    }

    static int digit(String material,boolean head,int damage,int maxDamage){
        if(damage<0||damage>=maxDamage)return 0;
        return switch(material){
            case "leather" -> 1;
            case "chainmail" -> 2;
            case "iron" -> 3;
            case "gold" -> 4;
            case "diamond" -> 5;
            case "netherite" -> 6;
            case "turtle" -> head?7:0;
            default -> 0;
        };
    }

    static int pack(int head,int chest,int legs,int feet){
        return head*1000+chest*100+legs*10+feet;
    }
}
