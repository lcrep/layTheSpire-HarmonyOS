package com.stsvita.backend;

import com.megacrit.cardcrawl.actions.GameActionManager;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.GameCursor;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.helpers.input.InputHelper;
import com.megacrit.cardcrawl.rooms.AbstractRoom;

public final class HarmonyTouch {
    private static boolean hiding;
    private static int lastTurn=-1, lastPlayed=-1;
    private static boolean enemy;
    private static Object previousRoom;

    static void syncCursor() {
        boolean touch = Settings.isTouchScreen && !Settings.isControllerMode;
        if (touch || hiding) GameCursor.hidden = touch;
        if (touch != hiding) VitaNatives.log("[input] touchscreen="+touch);
        hiding = touch;
    }

    // Runs after the original input poll has updated the previous button state.
    public static void afterPoll() {
        if (VitaNatives.cancelled()==0) return;
        InputHelper.touchDown=false;
        InputHelper.touchUp=false;
        InputHelper.justClickedLeft=false;
        if (CardCrawlGame.mode!=CardCrawlGame.GameMode.GAMEPLAY) return;
        var player=AbstractDungeon.player;
        if (player==null || (player.hoveredCard==null && !player.inSingleTargetMode && !player.isDraggingCard)) return;
        InputHelper.justReleasedClickLeft=false;
        player.releaseCard();
        syncCursor();
        VitaNatives.log("[battle] cancelled selection");
    }

    static void observeBattle() {
        if (CardCrawlGame.mode!=CardCrawlGame.GameMode.GAMEPLAY) {
            previousRoom=null;
            return;
        }
        var node=AbstractDungeon.currMapNode;
        var player=AbstractDungeon.player;
        var manager=AbstractDungeon.actionManager;
        if (node==null || node.room==null || player==null || manager==null) return;
        var room=node.room;
        if (room.phase!=AbstractRoom.RoomPhase.COMBAT) {
            if (previousRoom==room && room.phase==AbstractRoom.RoomPhase.COMPLETE)
                VitaNatives.log("[battle] complete");
            previousRoom=null;
            return;
        }
        int played=manager.cardsPlayedThisCombat.size();
        if (previousRoom!=room || lastTurn!=GameActionManager.turn || played!=lastPlayed
                || enemy!=manager.turnHasEnded) {
            previousRoom=room;
            lastTurn=GameActionManager.turn;
            lastPlayed=played;
            enemy=manager.turnHasEnded;
            VitaNatives.log("[battle] turn="+lastTurn+" played="+played+" turnEnded="+enemy
                +" hp="+player.currentHealth+" block="+player.currentBlock+" hand="+player.hand.size());
        }
    }
}
