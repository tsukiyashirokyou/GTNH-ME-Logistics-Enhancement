package com.kyou.gtnhmelogisticsenhancement.tile;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.junit.Test;

import appeng.tile.inventory.AppEngInternalInventory;

public class CellSlotOccupancyTest {

    @Test
    public void slotCallbacksTrackEachGroupThroughInsertionAndRemoval() throws Exception {
        final CellHandlerCacheTest.TestDrive drive = new CellHandlerCacheTest.TestDrive();
        drive.publishOnChange = false;
        final int lastGroup = DriveSlotLayout.GROUP_COUNT - 1;
        final int lastSlot = DriveSlotLayout.TOTAL_SLOTS - 1;
        final ItemStack cell = new ItemStack(new Item());
        assertFalse(drive.hasTransferCells(0));
        assertFalse(drive.hasTransferCells(lastGroup));

        drive.setInventorySlotContents(0, cell.copy());
        drive.setInventorySlotContents(1, cell.copy());
        drive.setInventorySlotContents(lastSlot, cell);
        // This callback carries neither a removed nor an added stack.
        ((AppEngInternalInventory) drive.getInternalInventory()).markDirty(1);
        assertTrue(drive.hasTransferCells(0));
        assertTrue(drive.hasTransferCells(lastGroup));

        drive.setInventorySlotContents(0, null);
        assertTrue(drive.hasTransferCells(0));
        drive.decrStackSize(1, 1);
        assertFalse(drive.hasTransferCells(0));
        assertNull(drive.getStackInSlotOnClosing(lastSlot));
        assertSame(cell, drive.getStackInSlot(lastSlot));
        assertTrue(drive.hasTransferCells(lastGroup));

        assertSame(cell, drive.decrStackSize(lastSlot, 1));
        assertFalse(drive.hasTransferCells(lastGroup));
    }

    @Test
    public void emptyNbtReloadClearsPreviouslyOccupiedGroups() throws Exception {
        final CellHandlerCacheTest.TestDrive drive = new CellHandlerCacheTest.TestDrive();
        drive.publishOnChange = false;
        final int lastGroup = DriveSlotLayout.GROUP_COUNT - 1;
        final ItemStack cell = new ItemStack(new Item());
        drive.setInventorySlotContents(0, cell.copy());
        drive.setInventorySlotContents(DriveSlotLayout.slot(lastGroup, 0), cell);
        assertTrue(drive.hasTransferCells(0));
        assertTrue(drive.hasTransferCells(lastGroup));

        drive.readFromNBT_AEBaseInvTile(new NBTTagCompound());
        assertFalse(drive.hasTransferCells(0));
        assertFalse(drive.hasTransferCells(lastGroup));
    }
}
