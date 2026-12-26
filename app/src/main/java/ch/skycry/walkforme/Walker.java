package ch.skycry.walkforme;

/** Avance le long d'une suite de points à une vitesse donnée. Aucun lien avec Android : testable seul. */
final class Walker {
    private static final double R = 6371008.8;

    private final double[] lat, lng, cum;
    /** Vitesse de chaque tronçon en m/s (voiture), ou null pour une marche à vitesse constante. */
    private final double[] speeds;
    private double done, current;

    Walker(double[] lat, double[] lng) { this(lat, lng, null); }

    Walker(double[] lat, double[] lng, double[] speeds) {
        if (speeds != null && speeds.length != lat.length - 1) throw new IllegalArgumentException("Une vitesse par tronçon");
        this.speeds = speeds;
        if (lat.length < 2 || lat.length != lng.length) throw new IllegalArgumentException("Il faut au moins 2 points");
        this.lat = lat;
        this.lng = lng;
        cum = new double[lat.length];
        for (int i = 1; i < lat.length; i++) cum[i] = cum[i - 1] + distance(lat[i - 1], lng[i - 1], lat[i], lng[i]);
    }

    double total() { return cum[cum.length - 1]; }
    double done() { return done; }
    boolean finished() { return done >= total(); }

    boolean car() { return speeds != null; }
    double speed() { return current; }

    /** Avance pendant dt secondes. La voiture accélère et freine progressivement. */
    void drive(double dt, double walkSpeed) {
        if (speeds == null) {
            current = walkSpeed;
            advance(walkSpeed * dt);
            return;
        }
        while (dt > 0 && !finished()) {
            double h = Math.min(dt, 1);
            double target = Math.min(speeds[segment() - 1], Math.sqrt(2 * 1.5 * (total() - done)) + 0.5);
            current = target > current ? Math.min(target, current + 1.8 * h) : Math.max(target, current - 3 * h);
            advance(current * h);
            dt -= h;
        }
    }

    /** Secondes restantes environ. */
    double remaining(double walkSpeed) {
        if (speeds == null) return (total() - done) / walkSpeed;
        int i = segment();
        double t = (cum[i] - done) / speeds[i - 1];
        for (i++; i < cum.length; i++) t += (cum[i] - cum[i - 1]) / speeds[i - 1];
        return t;
    }

    private int segment() {
        int a = 1, b = cum.length - 1;
        while (a < b) { int m = (a + b) / 2; if (cum[m] <= done) a = m + 1; else b = m; }
        return a;
    }

    double[][] points() { return new double[][] {lat, lng}; }

    void advance(double metres) { done = Math.min(total(), done + Math.max(0, metres)); }

    /** Résultat : latitude, longitude, cap en degrés. */
    double[] position() {
        int i = segment();
        while (i > 1 && cum[i] == cum[i - 1]) i--; // points en double : garder un vrai cap
        double seg = cum[i] - cum[i - 1];
        double t = seg == 0 ? 1 : Math.min(1, (done - cum[i - 1]) / seg);
        double dLng = wrap(lng[i] - lng[i - 1]);
        return new double[] {
            lat[i - 1] + (lat[i] - lat[i - 1]) * t,
            wrap(lng[i - 1] + dLng * t),
            bearing(lat[i - 1], lng[i - 1], lat[i], lng[i])
        };
    }

    static double wrap(double d) { return d > 180 ? d - 360 : d < -180 ? d + 360 : d; }

    static double distance(double la1, double lo1, double la2, double lo2) {
        double p1 = Math.toRadians(la1), p2 = Math.toRadians(la2);
        double a = Math.pow(Math.sin((p2 - p1) / 2), 2)
                + Math.cos(p1) * Math.cos(p2) * Math.pow(Math.sin(Math.toRadians(lo2 - lo1) / 2), 2);
        return 2 * R * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    static double bearing(double la1, double lo1, double la2, double lo2) {
        double p1 = Math.toRadians(la1), p2 = Math.toRadians(la2), dl = Math.toRadians(lo2 - lo1);
        double b = Math.toDegrees(Math.atan2(Math.sin(dl) * Math.cos(p2),
                Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl)));
        return (b + 360) % 360;
    }
}
