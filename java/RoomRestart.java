package com.stsvita.backend;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.google.gson.Gson;
import com.megacrit.cardcrawl.characters.AbstractPlayer.PlayerClass;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.helpers.SaveHelper;
import com.megacrit.cardcrawl.unlock.UnlockTracker;
import com.megacrit.cardcrawl.ui.buttons.CancelButton;
import com.badlogic.gdx.math.Matrix4;
import com.megacrit.cardcrawl.helpers.Hitbox;
import com.megacrit.cardcrawl.helpers.ImageMaster;
import com.megacrit.cardcrawl.helpers.input.InputHelper;
import com.megacrit.cardcrawl.rooms.*;
import com.megacrit.cardcrawl.neow.NeowRoom;
import com.megacrit.cardcrawl.saveAndContinue.SaveAndContinue;
import com.megacrit.cardcrawl.saveAndContinue.SaveFile;
import com.megacrit.cardcrawl.screens.mainMenu.MainMenuScreen;
import com.megacrit.cardcrawl.screens.options.OptionsPanel;

/** Game-thread only. Keep the validated entry save alive through the normal dungeon reset. */
public final class RoomRestart {
    private static CancelButton button;
    private static final Matrix4 saved=new Matrix4(), shifted=new Matrix4();
    private static float offset() { return 124f*Settings.scale; }
    private static String message;
    private static float messageTime;
    private static SaveFile pending;
    private static PlayerClass hero;
    private static int slot;
    private static boolean resuming;
    private static boolean resetQueued;
    private static float opacity;
    private static float coveredSeconds;
    private static String entryJson;
    private static int entrySlot;
    private static PlayerClass entryHero;

    // POST_NEOW replaces the normal autosave once a blessing is taken.
    public static void capture(String json, SaveFile save) {
        if (NeowRoom.class.getName().equals(save.current_room) && save.chose_neow_reward) return;
        // Keep immutable JSON only. Loading mutates the lists inside SaveFile.
        entryJson=null;
        if (save.post_combat || AbstractDungeon.player==null || json==null || json.length()>524288) return;
        entryJson=json;
        entrySlot=CardCrawlGame.saveSlot;
        entryHero=AbstractDungeon.player.chosenClass;
    }

    public static void onOpen() {
        button=null;
        message=null;
        messageTime=0;
    }

    // Both ordinary map nodes and question marks can produce these fights.
    private static boolean normalOrElite(AbstractRoom room) {
        return room.getClass()==MonsterRoom.class || room.getClass()==MonsterRoomElite.class;
    }

    private static boolean visible() {
        if (CardCrawlGame.mode!=CardCrawlGame.GameMode.GAMEPLAY || CardCrawlGame.loadingSave
                || AbstractDungeon.screen!=AbstractDungeon.CurrentScreen.SETTINGS
                || !AbstractDungeon.isScreenUp || AbstractDungeon.loading_post_combat
                || AbstractDungeon.isFadingOut || AbstractDungeon.isFadingIn) return false;
        var settings=AbstractDungeon.settingsScreen;
        var player=AbstractDungeon.player;
        var node=AbstractDungeon.currMapNode;
        if (settings==null || settings.exitPopup.shown || settings.abandonPopup.shown
                || player==null || player.isDead || player.isDying || player.currentHealth<=0
                || node==null || node.room==null) return false;
        var room=node.room;
        if (room instanceof EventRoom || room instanceof TreasureRoomBoss || room instanceof NeowRoom
                || room instanceof ShopRoom || room instanceof RestRoom || room instanceof TreasureRoom) return true;
        return (normalOrElite(room) || (room.getClass()==MonsterRoomBoss.class && !room.combatEvent))
                && !room.isBattleOver && room.phase==AbstractRoom.RoomPhase.COMBAT;
    }

    private static Hitbox control() {
        if (button==null) {
            button=new CancelButton();
            button.showInstantly("重开本房间");
        }
        var back=AbstractDungeon.overlayMenu.cancelButton;
        button.current_x=back.current_x;
        button.hb.move(back.hb.cX,back.hb.cY+offset());
        return button.hb;
    }

    // Called only in the in-run SettingsScreen, never in the main menu.
    public static void update(OptionsPanel panel) {
        if (pending!=null) return;
        if (!visible()) {
            onOpen();
            panel.update();
            return;
        }
        if (messageTime>0) messageTime-=Gdx.graphics.getDeltaTime();
        Hitbox hb=control();
        hb.update();
        if (InputHelper.justClickedLeft && hb.hovered) {
            hb.clickStarted=true;
            return;
        }
        if (hb.clicked) {
            hb.clicked=false;
            hb.clickStarted=false;
            request();
            return;
        }
        if (!hb.clickStarted) panel.update();
    }

    public static void render(SpriteBatch batch) {
        if (!visible()) return;
        control();
        button.buttonText=messageTime>0 ? message : "重开本房间";
        saved.set(batch.getTransformMatrix());
        batch.setTransformMatrix(shifted.set(saved).translate(0,offset(),0));
        try { button.render(batch); }
        finally { batch.setTransformMatrix(saved); }
    }

    public static boolean hideSettings() { return opacity>0; }

    private static float advanceCover(float dt) {
        coveredSeconds+=Math.min(0.25f,Math.max(0f,dt));
        if (coveredSeconds>=12f) {
            VitaNatives.log("[restart] transition timeout; releasing overlay");
            pending=null;
            hero=null;
            resetQueued=resuming=false;
            opacity=0;
            return 0;
        }
        if (pending==null && !CardCrawlGame.loadingSave) {
            if (CardCrawlGame.mode!=CardCrawlGame.GameMode.GAMEPLAY) opacity=0;
            else if (AbstractDungeon.currMapNode!=null && AbstractDungeon.currMapNode.room!=null
                    && !AbstractDungeon.isFadingOut && !AbstractDungeon.isFadingIn)
                opacity=Math.max(0f,opacity-Math.min(dt,0.05f)/0.16f);
        }
        return opacity;
    }

    public static void cover(SpriteBatch batch) {
        if (opacity<=0 || advanceCover(Gdx.graphics.getDeltaTime())<=0) return;
        batch.setColor(0f,0f,0f,opacity);
        batch.draw(ImageMaster.WHITE_SQUARE_IMG,0,0,Settings.WIDTH,Settings.HEIGHT);
        batch.setColor(Color.WHITE);
    }

    public static void addProfile() {
        var slots=CardCrawlGame.saveSlotPref;
        int original=CardCrawlGame.saveSlot;
        if (slots.getBoolean("FULL_PROFILE_CREATED",false)) return;
        for (int i=2;i>=0;i--) {
            String name=SaveHelper.slotName("PROFILE_NAME",i);
            if (i==original || !slots.getString(name,"").isEmpty()) continue;
            try {
                CardCrawlGame.saveSlot=i;
                var progress=SaveHelper.getPrefs("STSUnlockProgress");
                var unlocks=SaveHelper.getPrefs("STSUnlocks");
                var player=SaveHelper.getPrefs("STSPlayer");
                for (String id:new String[]{"The Silent","Defect","Watcher"}) unlocks.putInteger(id,2);
                for (PlayerClass c:PlayerClass.values()) {
                    progress.putInteger(c+"UnlockLevel",5);
                    player.putBoolean(c.name()+"_WIN",true);
                    for (int level=0;level<5;level++)
                        for (var item:UnlockTracker.getUnlockBundle(c,level)) unlocks.putInteger(item.key,2);
                }
                for (String id:new String[]{"Vagabond","TheSilent","Defect","Watcher"}) {
                    var stats=SaveHelper.getPrefs("STSData"+id);
                    stats.putInteger("WIN_COUNT",1);
                    stats.putInteger("ASCENSION_LEVEL",20);
                    stats.flush();
                }
                progress.flush();
                unlocks.flush();
                player.flush();
                slots.putString(name,"全解锁");
                slots.putBoolean("FULL_PROFILE_CREATED",true);
                slots.flush();
                return;
            } finally { CardCrawlGame.saveSlot=original; }
        }
    }

    private static boolean matches(SaveFile save) {
        var node=AbstractDungeon.currMapNode;
        // The game writes ENTER_ROOM before rolling a question mark's actual room.
        boolean rolledEvent=save!=null && EventRoom.class.getName().equals(save.current_room)
                && (node.room instanceof ShopRoom || node.room instanceof TreasureRoom
                    || (node.room.combatEvent && normalOrElite(node.room)));
        if (save==null || save.post_combat || Settings.seed==null || save.seed!=Settings.seed.longValue()
                || save.floor_num!=AbstractDungeon.floorNum || save.act_num!=AbstractDungeon.actNum
                || save.level_name==null || !save.level_name.equals(AbstractDungeon.id)
                || save.room_x!=node.x || save.room_y!=node.y
                || (!rolledEvent && !node.room.getClass().getName().equals(save.current_room))
                || save.is_ascension_mode!=AbstractDungeon.isAscensionMode
                || save.ascension_level!=AbstractDungeon.ascensionLevel
                || save.is_daily!=Settings.isDailyRun || save.is_trial!=Settings.isTrial) return false;
        if (save.current_health<=0 || save.max_health<save.current_health
                || save.cards==null || save.relics==null || save.relic_counters==null
                || save.relics.size()!=save.relic_counters.size() || save.potions==null
                || save.path_x==null || save.path_y==null || save.path_x.size()!=save.path_y.size()
                || save.monster_list==null || save.elite_monster_list==null || save.boss_list==null
                || save.event_list==null || save.common_relics==null || save.uncommon_relics==null
                || save.rare_relics==null || save.boss_relics==null || save.shop_relics==null) return false;
        for (var card:save.cards) if (card==null || card.id==null) return false;
        return true;
    }

    private static void fail(String text) {
        message=text;
        messageTime=2.5f;
        VitaNatives.log("[restart] "+text);
    }

    private static SaveFile readEntry(PlayerClass chosen) {
        Gson gson=new Gson();
        if (entryJson!=null && entrySlot==CardCrawlGame.saveSlot && entryHero==chosen) {
            try {
                SaveFile cached=gson.fromJson(entryJson,SaveFile.class);
                if (matches(cached)) return cached;
            } catch (RuntimeException ignored) {
                VitaNatives.log("[restart] unreadable snapshot, trying disk");
            }
            entryJson=null;
        }
        SaveFile disk=gson.fromJson(SaveAndContinue.loadSaveString(chosen),SaveFile.class);
        return matches(disk) ? disk : null;
    }

    private static void request() {
        var player=AbstractDungeon.player;
        SaveFile save;
        try {
            // The ordinary file loader can exit the game on failure or fall back
            // to a previous room. Only inspect the active slot's primary save here.
            boolean neow=AbstractDungeon.getCurrRoom() instanceof NeowRoom;
            save=readEntry(player.chosenClass);
            if (neow && save!=null && save.chose_neow_reward) {
                fail("无祝福前存档");
                return;
            }
            if (save==null) {
                fail("无匹配进房存档");
                return;
            }
        } catch (RuntimeException ex) {
            fail("存档读取失败");
            return;
        }
        pending=save;
        coveredSeconds=0;
        opacity=1;
        resetQueued=true;
        hero=player.chosenClass;
        slot=CardCrawlGame.saveSlot;
        resuming=false;
        VitaNatives.log("[restart] entry floor="+save.floor_num+" x="+save.room_x+" y="+save.room_y);
        CardCrawlGame.music.fadeAll();
        if (player.stance!=null) player.stance.stopIdleSfx();
        AbstractDungeon.getCurrRoom().clearEvent();
        AbstractDungeon.closeCurrentScreen();
    }

    // Called before updateFade on the frame after the settings click.
    public static void beginReset() {
        if (!resetQueued) return;
        resetQueued=false;
        if (pending==null || slot!=CardCrawlGame.saveSlot) {
            pending=null;
            hero=null;
            opacity=0;
            return;
        }
        CardCrawlGame.startOver();
        CardCrawlGame.fadeToBlack(0.001f);
    }

    // CardCrawlGame.update calls this immediately after the engine has reset the dungeon.
    public static void updateMenu(MainMenuScreen menu) {
        if (pending==null || slot!=CardCrawlGame.saveSlot || resuming) {
            if (pending!=null || !CardCrawlGame.loadingSave) entryJson=null;
            if (pending!=null) opacity=0;
            pending=null;
            hero=null;
            resuming=false;
            menu.update();
            return;
        }
        resuming=true;
        CardCrawlGame.chosenCharacter=hero;
        CardCrawlGame.loadingSave=true;
        menu.fadeOutMusic();
        menu.isFadingOut=true;
        menu.fadedOut=true;
    }

    public static SaveFile load(PlayerClass chosen) {
        if (pending==null) return SaveAndContinue.loadSaveFile(chosen);
        SaveFile save=pending;
        boolean valid=resuming && chosen==hero && slot==CardCrawlGame.saveSlot;
        pending=null;
        hero=null;
        resuming=false;
        if (!valid) {
            opacity=0;
            return SaveAndContinue.loadSaveFile(chosen);
        }
        VitaNatives.log("[restart] resume floor="+save.floor_num);
        return save;
    }
}
