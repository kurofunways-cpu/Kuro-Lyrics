package io.github.kurofunways.lyrics;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import com.formdev.flatlaf.FlatDarkLaf;
import static javax.swing.SwingConstants.*;

final class Theme {
    static final Color BG=new Color(0x100F14),SIDE=new Color(0x17151D),CARD=new Color(0x211F29),
        LINE=new Color(0x37333E),INK=new Color(0xFAF8FA),MUTED=new Color(0xBDB6C5),ACCENT=new Color(0xDD2949),ROSE=new Color(0xFF8095);
    static void install(){
        FlatDarkLaf.setup();
        UIManager.put("defaultFont",new Font("Dialog",Font.PLAIN,14));
        UIManager.put("Button.arc",18);UIManager.put("Component.arc",14);
        UIManager.put("Button.background",new Color(0x33303D));
        UIManager.put("TextComponent.arc",14);UIManager.put("Component.focusWidth",1);
        UIManager.put("TextField.margin",new Insets(9,12,9,12));
        UIManager.put("TextField.background",new Color(0x17161E));
        UIManager.put("Component.focusColor",ROSE);UIManager.put("Component.focusedBorderColor",ROSE);
        UIManager.put("Panel.background",BG);UIManager.put("Label.foreground",INK);
        UIManager.put("Button.foreground",INK);UIManager.put("Button.margin",new Insets(9,14,9,14));
        UIManager.put("Slider.trackValueColor",ACCENT);UIManager.put("Slider.thumbColor",ROSE);
        UIManager.put("List.selectionBackground",new Color(0x68273B));
        UIManager.put("List.background",CARD);UIManager.put("List.foreground",INK);
        UIManager.put("ScrollPane.border",new EmptyBorder(0,0,0,0));
    }
    static JPanel panel(LayoutManager layout,JComponent... components){
        JPanel p=new JPanel(layout);p.setOpaque(false);
        for(JComponent c:components)p.add(c);return p;
    }
    static JPanel row(JComponent... parts){return panel(new FlowLayout(FlowLayout.LEFT,6,2),parts);}
    static JPanel border(JComponent top,JComponent center,JComponent bottom){
        JPanel p=panel(new BorderLayout(12,12));
        if(top!=null)p.add(top,BorderLayout.NORTH);
        if(center!=null)p.add(center,BorderLayout.CENTER);
        if(bottom!=null)p.add(bottom,BorderLayout.SOUTH);
        return p;
    }
    static JPanel card(JComponent top,JComponent center,JComponent bottom){
        JPanel p=border(top,center,bottom);
        p.setBackground(CARD);p.setOpaque(true);
        p.setBorder(new EmptyBorder(18,20,18,20));return p;
    }
    static JLabel label(String s,int size,Color color){
        JLabel l=new JLabel(s);l.putClientProperty("html.disable",true);
        l.setForeground(color);l.setFont(l.getFont().deriveFont(size>=17?Font.BOLD:Font.PLAIN,(float)size));return l;
    }
    static JButton button(String name,boolean primary,Runnable action){
        JButton b=new JButton(name);b.setFocusPainted(false);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        if(primary){b.setBackground(ACCENT);b.setFont(b.getFont().deriveFont(Font.BOLD));}
        b.addActionListener(e->action.run());return b;
    }
    static JTextField field(String prompt){
        JTextField f=new JTextField();f.putClientProperty("JTextField.placeholderText",prompt);
        return f;
    }
    static BufferedImage icon(){
        BufferedImage image=new BufferedImage(128,128,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=image.createGraphics();g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setPaint(new GradientPaint(0,0,new Color(0xFF4064),120,120,new Color(0xA80936)));
        g.fillRoundRect(0,0,128,128,38,38);g.setColor(Color.WHITE);
        int[] h={28,66,92,52,30};
        for(int i=0;i<5;i++)g.fillRoundRect(18+i*20,64-h[i]/2,12,h[i],12,12);
        g.dispose();return image;
    }
    static final class Stage extends JPanel {
        BufferedImage image;
        String title,subtitle;
        Stage(String title,String subtitle,int h){
            this.title=title;this.subtitle=subtitle;
            setPreferredSize(new Dimension(320,h));setMinimumSize(new Dimension(120,72));
        }
        void set(BufferedImage photo){image=photo;repaint();}
        @Override protected void paintComponent(Graphics graphics){
            Graphics2D g=(Graphics2D)graphics.create();
            int w=getWidth(),h=getHeight();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setClip(new RoundRectangle2D.Float(0,0,w,h,22,22));
            if(image!=null){
                g.setColor(Color.BLACK);g.fillRect(0,0,w,h);
                double s=Math.min((double)w/image.getWidth(),(double)h/image.getHeight());
                int x=(int)(image.getWidth()*s),y=(int)(image.getHeight()*s);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(image,(w-x)/2,(h-y)/2,x,y,null);
            }else{
                g.setPaint(new GradientPaint(0,0,new Color(0x291832),0,h,new Color(0xF05264)));
                g.fillRect(0,0,w,h);
                g.setColor(new Color(0xFBBDAB));int sun=Math.min(w/4,h*2/3);
                g.fillOval(w*4/5-sun/2,h*2/5-sun/2,sun,sun);
                java.util.Random rand=new java.util.Random(8);
                for(int i=0;i<85;i++){g.setColor(new Color(255,235,215,140));g.fillOval(rand.nextInt(Math.max(1,w)),rand.nextInt(Math.max(1,h/2)),2,2);}
                for(int k=0;k<3;k++){
                    Path2D.Float m=new Path2D.Float();m.moveTo(0,h);
                    for(int i=0;i<=24;i++)m.lineTo(w*i/24f,h*(.42+.18*k+rand.nextFloat()*.21+.10*Math.sin(i*1.3+k)));
                    m.lineTo(w,h);m.closePath();g.setColor(new Color(new int[]{0x75334B,0x411F39,0x23152A}[k]));g.fill(m);
                }
                g.setPaint(new GradientPaint(0,0,new Color(0x17121F),w*.85f,0,new Color(20,15,28,0)));
                g.fillRect(0,0,w,h);
                g.setColor(INK);g.setFont(getFont().deriveFont(Font.BOLD,w<500?21f:30f));
                g.drawString(title,24,h/2);
                g.setColor(new Color(0xF2D9E5));g.setFont(getFont().deriveFont(14f));
                g.drawString(subtitle,25,h/2+27);
            }
            g.dispose();
        }
    }
}
