package com.amethystmod.block;

import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.BooleanProperty;
import net.minecraft.state.property.Properties;

/** The bottom-centre block of an old portal frame; frames are lit by the code that builds them (the old portals were replaced by rifts). */
public class PortalKeystoneBlock extends Block {
	public static final BooleanProperty LIT = Properties.LIT;

	public PortalKeystoneBlock(AbstractBlock.Settings settings) {
		super(settings);
		setDefaultState(getStateManager().getDefaultState().with(LIT, false));
	}

	@Override
	protected void appendProperties(StateManager.Builder<Block, BlockState> builder) {
		builder.add(LIT);
	}
}
