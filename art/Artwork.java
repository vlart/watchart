import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Random;
import javax.imageio.ImageIO;

// Original landscape illustrations. Run from the project root with java art/Artwork.java.
public class Artwork {
    static Random r = new Random(501);
    static BufferedImage image;
    static Graphics2D g;
    static int w, h;
    static Color c(int rgb) { return new Color(rgb); }
    static void start(int width,int height,int scale) {
        w=width; h=height;
        image=new BufferedImage(w*scale,h*scale,BufferedImage.TYPE_INT_RGB);
        g=image.createGraphics();
        g.scale(scale,scale);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
    }
    static void wash(int a,int b) {
        g.setPaint(new GradientPaint(0,0,c(a),0,h,c(b)));
        g.fillRect(0,0,w,h);
    }
    static void glow(int x,int y,int size,int color) {
        g.setPaint(new RadialGradientPaint(x,y,size,new float[]{0,1},
                new Color[]{c(color),new Color(color,true)}));
        g.fillRect(0,0,w,h);
    }
    static void stars(int n) {
        for(int i=0;i<n;i++) {
            int a=30+r.nextInt(180);
            g.setColor(new Color(233,253,255,a));
            double size=r.nextFloat()*1.25;
            g.fill(new Ellipse2D.Double(r.nextDouble()*w,r.nextDouble()*h,size,size));
        }
    }
    static void disc(int x,int y,int rad,int a,int b) {
        g.setPaint(new GradientPaint(x-rad,y-rad,c(a),x+rad*.34f,y+rad*.44f,c(b)));
        g.fillOval(x-rad,y-rad,rad*2,rad*2);
    }
    static void ridge(int y,int amp,int color,int phase,boolean forest) {
        g.setColor(c(color));
        double last=0;
        for(int i=0;i<2*w;i++) {
            double x=i*.5, t=x+phase;
            last=last*.945+r.nextGaussian()*.85;
            double f=y+amp*(.47*Math.sin(.033*t)+.14*Math.sin(.12*t)+.7*Math.sin(.008*t)) + last;
            g.fill(new Rectangle2D.Double(x,f,1,h));
            if (forest && r.nextDouble()<.35) {
                double l=(.15+r.nextDouble())*amp*1.9;
                for(int k=0;k<4;k++) {
                    double a=.04*l*(k+1);
                    Path2D tree=new Path2D.Double();
                    tree.moveTo(x,f-l+k*l*.16);
                    tree.lineTo(x+a,f-.44*l+k*l*.17);
                    tree.lineTo(x-a,f-.44*l+k*l*.17);
                    g.fill(tree);
                }
            }
        }
    }
    static void save(String name,int noise) throws Exception {
        g.dispose();
        for(int y=0;y<image.getHeight();y++) for(int x=0;x<image.getWidth();x++) {
            int p=image.getRGB(x,y), d=(int)(r.nextGaussian()*noise), out=0;
            for(int i=0;i<=16;i+=8) out |= Math.max(0,Math.min(255,((p>>i)&255)+d))<<i;
            image.setRGB(x,y,out);
        }
        File file=new File("app/src/main/res/"+name);
        file.getParentFile().mkdirs();
        ImageIO.write(image,name.endsWith(".png")?"png":"jpg",file);
    }
    static void ring(int x,int y,int rad) {
        glow(x-20,y-14,rad*2,0x95e7ea);
        AffineTransform old=g.getTransform();
        g.rotate(-.34,x,y);
        for(int i=0;i<42;i++) {
            g.setColor(new Color(201,253,246,r.nextInt(120)));
            double a=rad*(1.15+r.nextDouble()*.66);
            g.draw(new Ellipse2D.Double(x-a,y-a*.16,a*2,a*.32));
        }
        disc(x,y,rad,0xe2ffea,0x0a2638);
        for(int i=0;i<40;i++) {
            g.setColor(new Color(163,230,224,r.nextInt(125)));
            double a=rad*(1.15+r.nextDouble()*.66);
            g.draw(new Arc2D.Double(x-a,y-a*.16,a*2,a*.32,180,180,Arc2D.OPEN));
        }
        g.setTransform(old);
    }
    static void scene() {
        wash(0x040d1f,0x235c72);
        glow(766,180,287,0x4baca9);
        stars(1250);
        ring(751,119,69);
        glow(676,222,138,0xffad72);
        ridge(196,27,0x456e77,45,false);
        ridge(217,31,0x254a5d,189,false);
        ridge(247,34,0x142b3b,365,false);
        ridge(274,39,0x0a1424,351,true);
        g.setPaint(new GradientPaint(340,0,c(0x090e19),799,0,new Color(0x00090e19,true)));
        g.fillRect(0,0,w,h);
        g.setPaint(new GradientPaint(0,190,new Color(0x00090e19,true),0,288,c(0x090e19)));
        g.fillRect(0,190,w,130);
    }
    static void tower(int x,int y,int width,int color) {
        g.setColor(c(color));
        g.fillRect(x-width/2,y,width,260);
        g.fillPolygon(new int[]{x-width*2/3,x,x+width*2/3},new int[]{y,y-width,y},3);
        for(int row=y+8;row<260;row+=14) {
            for(int i=x-width/2+3;i<x+width/2-3;i+=9) {
                g.setColor(c(r.nextBoolean()?0xffcd86:0x201d43));
                g.fillRect(i,row,4,7);
            }
        }
    }
    // Coordinates in a 128-unit square. Transparent cutouts survive themed launchers.
    static void planet(Graphics2D canvas, double x, double y, double size) {
        Graphics2D p = (Graphics2D) canvas.create();
        p.translate(x, y);
        p.scale(size / 128, size / 128);
        p.translate(64, 64);
        AffineTransform tilt = AffineTransform.getRotateInstance(Math.toRadians(-25));
        Area body = new Area(new Ellipse2D.Double(-41, -41, 82, 82));
        Area belt = new Area(new Ellipse2D.Double(-62, -19, 124, 45));
        belt.subtract(new Area(new Ellipse2D.Double(-54, -16, 108, 34)));
        belt.transform(tilt);

        // Leave a clear gap where the ring passes in front of the planet.
        Area gap = new Area(new Ellipse2D.Double(-67,-26,134,57));
        gap.subtract(new Area(new Ellipse2D.Double(-53,-18,106,31)));
        gap.intersect(new Area(new Rectangle2D.Double(-67,0,134,40)));
        gap.transform(tilt);
        Area back = new Area(new Ellipse2D.Double(-45,-45,90,90));
        back.intersect(new Area(tilt.createTransformedShape(new Rectangle2D.Double(-62,-40,124,40))));
        belt.subtract(back);
        body.subtract(gap);
        Path2D play = new Path2D.Double();
        play.moveTo(-12,-19);
        play.quadTo(-12,-25,-6,-22);
        play.lineTo(18,-8);
        play.quadTo(24,-4,18,0);
        play.lineTo(-6,14);
        play.quadTo(-12,17,-12,11);
        play.closePath();
        play.transform(AffineTransform.getTranslateInstance(0,-3.5));
        body.subtract(new Area(play));
        p.setPaint(new LinearGradientPaint(-22,-40,19,42,
                new float[]{0,.42f,.74f,1},new Color[]{c(0xd6fff3),c(0x64f6cd),c(0x0bc9be),c(0x3985ef)}));
        p.fill(body);
        p.setPaint(new LinearGradientPaint(-46,33,50,-31,new float[]{0,.48f,1},
                new Color[]{c(0x30d9df),c(0xb7ffeb),c(0xfff6ca)}));
        p.fill(belt);
        Path2D spark = new Path2D.Double();
        spark.moveTo(34,-54);
        spark.curveTo(35,-45,36,-44,45,-42);
        spark.curveTo(36,-40,35,-39,34,-30);
        spark.curveTo(32,-39,31,-40,23,-42);
        spark.curveTo(31,-44,32,-45,34,-54);
        p.setColor(c(0xffdf98));
        p.translate(4,-5);
        p.fill(spark);
        p.dispose();
    }

    static void output(String name, int width) throws Exception {
        g.dispose();
        int height = width * image.getHeight() / image.getWidth();
        BufferedImage out = new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
        Graphics2D render = out.createGraphics();
        render.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        render.drawImage(image.getScaledInstance(width,height,Image.SCALE_AREA_AVERAGING),0,0,null);
        render.dispose();
        File file = new File(name);
        file.getParentFile().mkdirs();
        ImageIO.write(out,"png",file);
    }

    static void branding() throws Exception {
        String res = "app/src/main/res/";
        image = new BufferedImage(1024,1024,BufferedImage.TYPE_INT_ARGB);
        g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        planet(g,0,0,1024);
        output(res+"drawable-nodpi/mark.png",384);

        start(128,128,8);
        wash(0x0d2438,0x080c1b);
        glow(25,87,94,0x104453);
        planet(g,1,1,126);
        output("docs/watchart-icon.png",512);
        // TV launchers before API 26 do not supply an adaptive mask.
        BufferedImage legacy = new BufferedImage(1024,1024,BufferedImage.TYPE_INT_ARGB);
        g = legacy.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setPaint(new TexturePaint(image, new Rectangle(0,0,1024,1024)));
        g.fillRoundRect(0,0,1024,1024,440,440);
        image = legacy;
        output(res+"mipmap-xxxhdpi/ic_launcher.png",192);

        start(320,180,4);
        wash(0x070d1e,0x10253a);
        glow(52,65,143,0x114452);
        glow(289,177,111,0x134254);
        r.setSeed(80);
        stars(115);
        planet(g,18,47,86);
        Font font = new Font("SansSerif",Font.BOLD,38).deriveFont(java.util.Map.of(
                java.awt.font.TextAttribute.TRACKING,-.045f,
                java.awt.font.TextAttribute.KERNING,java.awt.font.TextAttribute.KERNING_ON));
        Shape name = new java.awt.font.TextLayout("Watchart",font,g.getFontRenderContext()).getOutline(null);
        Rectangle2D bounds = name.getBounds2D();
        g.translate(111,90);
        g.scale(184 / bounds.getWidth(),1);
        g.translate(-bounds.getX(),-bounds.getCenterY());
        g.setColor(c(0xf8fcff));
        g.fill(name);
        output(res+"drawable-xhdpi/banner.png",320);
        output("docs/watchart-banner.png",960);
    }
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("brand")) { branding(); return; }
        start(960,300,2);
        scene();
        save("drawable-nodpi/horizon.jpg",2);
        start(200,260,3);
        wash(0x110d26,0xec6e35);
        glow(80,120,130,0xffaf52);
        disc(81,111,57,0xfff3c6,0xffac48);
        for(int j=0;j<5;j++) {
            Path2D p=new Path2D.Double();
            p.moveTo(-10,270);
            for(int i=-10;i<220;i++)
                p.lineTo(i,150+j*22+24*Math.sin(i*.019+j*3.8)+i*.03);
            p.lineTo(220,270);
            g.setPaint(new GradientPaint(0,140+j*20,c(new int[]{0xf99043,0xd94624,0x7c2430,0x3a1823,0x170e19}[j]),0,225+j*18,c(0x190f24)));
            g.fill(p);
        }
        g.setColor(c(0x170e19));
        g.fillOval(125,182,5,6);
        g.fillPolygon(new int[]{127,119,133},new int[]{181,204,205},3);
        save("drawable-nodpi/sands.jpg",6);

        start(200,260,3);
        wash(0x081c32,0x73dbd1);
        glow(98,114,120,0xb4ffc3);
        stars(230);
        disc(99,120,58,0xf2fff0,0xb7f9d2);
        ridge(155,30,0x448687,14,false);
        ridge(177,25,0x235067,267,true);
        ridge(214,33,0x112943,56,true);
        ridge(255,51,0x081421,94,true);
        save("drawable-nodpi/pines.jpg",5);

        start(200,260,3);
        wash(0x7d8ec3,0xffc4a6);
        glow(112,96,93,0xffede0);
        ridge(139,46,0x92839e,36,false);
        ridge(160,40,0x64546f,51,false);
        for(int i=0;i<7;i++) tower(10+i*30,169-Math.abs(3-i)*9,30,0xc65b64);
        tower(100,116,42,0xcd5765);
        tower(49,149,31,0xf68e85);
        tower(151,149,31,0xf68e85);
        g.setColor(c(0x712641));
        g.fillRect(0,183,200,7);
        g.setColor(c(0xffb59c));
        g.fillRect(0,190,200,70);
        for(int i=0;i<11;i++) {
            g.setColor(c(0x612e4c));
            g.fillRoundRect(6+i*18,198,9,44,9,10);
        }
        g.fillRect(99,57,2,20);
        g.setColor(c(0xda3440));
        g.fillRect(100,57,18,10);
        save("drawable-nodpi/hotel.jpg",5);

        start(200,260,3);
        wash(0x080d26,0x8a5cba);
        glow(135,163,151,0xff6f8e);
        stars(220);
        disc(121,123,45,0xffefe1,0xff627a);
        for(int j=0;j<3;j++) for(int x=-3;x<210;x+=14+r.nextInt(15)) {
            int y=(int)(62+100*Math.sin(x*.015)+j*27+r.nextInt(50));
            g.setColor(c(new int[]{0x593062,0x302454,0x131332}[j]));
            g.fillRect(x,y,23,250);
            g.fillRect(x+12,y-17,1,19);
            for(int i=0;i<28;i++) {
                g.setColor(c(r.nextBoolean()?0xea658a:0x7c64bc));
                g.fillRect(x+r.nextInt(6)*3,y+r.nextInt(35)*4,2,2);
            }
        }
        save("drawable-nodpi/city.jpg",5);

        start(200,260,3);
        wash(0x020d19,0x2a7192);
        stars(550);
        ring(101,104,54);
        ridge(211,27,0x488398,56,false);
        ridge(216,37,0x19375b,130,false);
        ridge(229,35,0x081a2a,49,false);
        save("drawable-nodpi/orbit.jpg",4);

        branding();
    }
}
