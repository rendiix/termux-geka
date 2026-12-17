package com.termux.view;

import org.junit.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class TerminalGraphicsRendererTest {

    @Test
    public void testBitmapPoolLimitsAndMultiThreadedDecodeExecutor() {
        assertEquals(12, TerminalGraphicsRenderer.BITMAP_POOL_MAX_ENTRIES);
        assertEquals(48 * 1024 * 1024, TerminalGraphicsRenderer.BITMAP_POOL_MAX_BYTES);

        ExecutorService exec = TerminalGraphicsRenderer.ensureDecodeExecutorLocked();
        assertTrue(exec instanceof ThreadPoolExecutor);
        ThreadPoolExecutor pool = (ThreadPoolExecutor) exec;
        assertTrue("corePoolSize >= 2", pool.getCorePoolSize() >= 2);
        assertEquals("corePoolSize equals maximumPoolSize for unbounded queue scaling",
            pool.getMaximumPoolSize(), pool.getCorePoolSize());
        assertTrue("maximumPoolSize between 2 and 4", pool.getMaximumPoolSize() >= 2 && pool.getMaximumPoolSize() <= 4);
        assertTrue("core thread timeout allowed", pool.allowsCoreThreadTimeOut());
    }

    @Test
    public void testTargetDecodeWorkersAvoidsSpuriousDoubleSpawn() {
        assertEquals(0, TerminalGraphicsRenderer.computeTargetDecodeWorkers(0, 0));
        assertEquals(1, TerminalGraphicsRenderer.computeTargetDecodeWorkers(0, 1));
        assertEquals(2, TerminalGraphicsRenderer.computeTargetDecodeWorkers(0, 2));
        assertEquals(2, TerminalGraphicsRenderer.computeTargetDecodeWorkers(0, 5));
        assertEquals(1, TerminalGraphicsRenderer.computeTargetDecodeWorkers(1, 0));
        assertEquals(2, TerminalGraphicsRenderer.computeTargetDecodeWorkers(1, 1));
        assertEquals(2, TerminalGraphicsRenderer.computeTargetDecodeWorkers(2, 3));
    }
}
