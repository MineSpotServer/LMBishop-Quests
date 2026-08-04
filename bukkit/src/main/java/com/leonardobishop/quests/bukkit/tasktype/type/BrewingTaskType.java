package com.leonardobishop.quests.bukkit.tasktype.type;

import com.google.common.collect.HashBasedTable;
import com.google.common.collect.Table;
import com.leonardobishop.quests.bukkit.BukkitQuestsPlugin;
import com.leonardobishop.quests.bukkit.item.QuestItem;
import com.leonardobishop.quests.bukkit.tasktype.BukkitTaskType;
import com.leonardobishop.quests.bukkit.util.TaskUtils;
import com.leonardobishop.quests.bukkit.util.constraint.TaskConstraintSet;
import com.leonardobishop.quests.common.player.QPlayer;
import com.leonardobishop.quests.common.player.questprogressfile.TaskProgress;
import com.leonardobishop.quests.common.quest.Quest;
import com.leonardobishop.quests.common.quest.Task;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.BrewerInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;

public final class BrewingTaskType extends BukkitTaskType {

    private final BukkitQuestsPlugin plugin;
    private final HashMap<Location, UUID> brewingStands = new HashMap<>();
    private final Table<String, String, QuestItem> fixedQuestItemCache = HashBasedTable.create();

    public BrewingTaskType(BukkitQuestsPlugin plugin) {
        super("brewing", TaskUtils.TASK_ATTRIBUTION_STRING, "Brew a potion using a specific ingredient or potion type.");
        this.plugin = plugin;

        super.addConfigValidator(TaskUtils.useRequiredConfigValidator(this, "amount"));
        super.addConfigValidator(TaskUtils.useIntegerConfigValidator(this, "amount"));
        super.addConfigValidator(TaskUtils.useItemStackConfigValidator(this, "ingredient"));
        super.addConfigValidator(TaskUtils.useIntegerConfigValidator(this, "data"));
        super.addConfigValidator(TaskUtils.useBooleanConfigValidator(this, "exact-match"));
        super.addConfigValidator(TaskUtils.useEnumConfigValidator(this, PotionType.class, "potion", null, false));
    }

    @Override
    public void onReady() {
        fixedQuestItemCache.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        final Inventory inventory = event.getInventory();
        if (!(inventory instanceof BrewerInventory)) {
            return;
        }

        final InventoryHolder holder = inventory.getHolder();
        if (holder == null) {
            return;
        }

        final Location location = inventory.getLocation();
        if (location == null) {
            return;
        }

        brewingStands.put(location, event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBrew(BrewEvent event) {
        UUID uuid = brewingStands.get(event.getBlock().getLocation());
        if (uuid == null) {
            return;
        }

        Player player = Bukkit.getPlayer(uuid);
        if (player == null || player.hasMetadata("NPC")) {
            return;
        }

        QPlayer qPlayer = plugin.getPlayerManager().getPlayer(uuid);
        if (qPlayer == null) {
            return;
        }

        final ItemStack ingredient = event.getContents().getIngredient();
        final ItemStack[] contents = event.getContents().getContents();
        final List<ItemStack> results = event.getResults();

        for (TaskUtils.PendingTask pendingTask : TaskUtils.getApplicableTasks(player, qPlayer, this, TaskConstraintSet.ALL)) {
            Quest quest = pendingTask.quest();
            Task task = pendingTask.task();
            TaskProgress taskProgress = pendingTask.taskProgress();

            if (task.hasConfigKey("ingredient")) {
                QuestItem questItem = fixedQuestItemCache.get(quest.getId(), task.getId());

                if (questItem == null) {
                    questItem = TaskUtils.getConfigQuestItem(task, "ingredient", "data");
                    fixedQuestItemCache.put(quest.getId(), task.getId(), questItem);
                }

                boolean exactMatch = TaskUtils.getConfigBoolean(task, "exact-match", true);
                if (!questItem.compareItemStack(ingredient, exactMatch)) {
                    super.debug("Ingredient does not match, continuing...", quest.getId(), task.getId(), player.getUniqueId());
                    continue;
                }
            }

            PotionType requiredPotionType = null;
            if (task.hasConfigKey("potion")) {
                requiredPotionType = PotionType.valueOf(task.getConfigValue("potion").toString());
            }

            int eventAmount = countMatchingResults(contents, results, requiredPotionType);

            super.debug(
                    "Player brewed " + eventAmount + " matching potions"
                            + (ingredient != null ? " using " + ingredient.getType() : "")
                            + (requiredPotionType != null ? " for potion type " + requiredPotionType : ""),
                    quest.getId(),
                    task.getId(),
                    player.getUniqueId()
            );

            if (eventAmount <= 0) {
                continue;
            }

            int progress = TaskUtils.incrementIntegerTaskProgress(taskProgress, eventAmount);
            super.debug("Updating task progress (now " + progress + ")", quest.getId(), task.getId(), player.getUniqueId());

            int amount = (int) task.getConfigValue("amount");

            if ((int) taskProgress.getProgress() >= amount) {
                super.debug("Marking task as complete", quest.getId(), task.getId(), player.getUniqueId());
                taskProgress.setProgress(amount);
                taskProgress.setCompleted(true);
            }

            TaskUtils.sendTrackAdvancement(player, quest, task, pendingTask, amount);
        }
    }

    private int countMatchingResults(ItemStack[] contents, List<ItemStack> results, PotionType requiredPotionType) {
        int eventAmount = 0;
        int resultSlots = Math.min(3, results.size());

        for (int i = 0; i < resultSlots; i++) {
            ItemStack previousItem = i < contents.length ? contents[i] : null;
            ItemStack resultItem = results.get(i);

            if (resultItem == null) {
                continue;
            }

            if (previousItem != null && previousItem.isSimilar(resultItem)) {
                continue;
            }

            if (requiredPotionType != null && !isPotionType(resultItem, requiredPotionType)) {
                continue;
            }

            eventAmount += resultItem.getAmount();
        }

        return eventAmount;
    }

    private boolean isPotionType(ItemStack itemStack, PotionType requiredPotionType) {
        if (!(itemStack.getItemMeta() instanceof PotionMeta potionMeta)) {
            return false;
        }

        return potionMeta.getBasePotionType() == requiredPotionType;
    }
}