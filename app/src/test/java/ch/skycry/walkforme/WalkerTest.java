package ch.skycry.walkforme;

import static org.junit.Assert.*;
import org.junit.Test;

public class WalkerTest {
    private Walker w() { return new Walker(new double[]{46.5, 46.51, 46.51}, new double[]{6.6, 6.6, 6.62}); }

    @Test public void distanceConnue() { assertEquals(111195, Walker.distance(0, 0, 1, 0), 5); }

    @Test public void uneHeureA5kmh() {
        Walker w = new Walker(new double[]{46, 47}, new double[]{6, 6});
        for (int s = 0; s < 3600; s++) w.advance(5 / 3.6);
        assertEquals(5000, w.done(), 0.01);
        double[] p = w.position();
        assertEquals(5000, Walker.distance(46, 6, p[0], p[1]), 1);
        assertEquals(0, p[2], 0.01);
    }

    @Test public void arriveEtResteAuBout() {
        Walker w = w();
        w.advance(1e6);
        assertTrue(w.finished());
        assertArrayEquals(new double[]{46.51, 6.62}, java.util.Arrays.copyOf(w.position(), 2), 1e-9);
    }

    @Test public void changeDeCapAuVirage() {
        Walker w = w();
        w.advance(500);
        assertEquals(0, w.position()[2], 0.1);
        w.advance(800);
        assertEquals(90, w.position()[2], 0.1);
    }

    @Test public void pointsEnDouble() {
        Walker w = new Walker(new double[]{46, 46, 46.01, 46.01}, new double[]{6, 6, 6, 6});
        for (double p : w.position()) assertFalse(Double.isNaN(p));
        w.advance(1e6);
        assertEquals(46.01, w.position()[0], 1e-9);
        assertEquals(0, w.position()[2], 0.01);
    }

    @Test public void voitureAccelereFreineEtArrive() {
        Walker w = new Walker(new double[]{46, 46.01, 46.02}, new double[]{6, 6, 6}, new double[]{13.9, 25});
        double eta = w.remaining(1), last = 0, max = 0;
        int s = 0;
        for (; !w.finished() && s < 1000; s++) {
            w.drive(1, 1);
            assertTrue(Math.abs(w.speed() - last) <= 3.001);
            last = w.speed();
            max = Math.max(max, last);
        }
        assertTrue(w.finished());
        assertEquals(25, max, 0.01);
        assertTrue(last < 5); // presque à l’arrêt (pas de 1 s)
        assertEquals(eta, s, 25);
    }

    @Test public void voitureApresUnLongSommeil() {
        Walker w = new Walker(new double[]{46, 47}, new double[]{6, 6}, new double[]{20});
        w.drive(600, 1);
        assertEquals(12000, w.done(), 150);
    }

    @Test public void traverseLaLigneDeDate() {
        Walker w = new Walker(new double[]{0, 0}, new double[]{179.9, -179.9});
        w.advance(w.total() * 0.75);
        assertEquals(-179.95, w.position()[1], 1e-6);
    }
}
