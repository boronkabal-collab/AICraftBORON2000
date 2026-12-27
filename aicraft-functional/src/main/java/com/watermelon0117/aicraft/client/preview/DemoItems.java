package com.watermelon0117.aicraft.client.preview;

import java.util.Arrays;

/** The gallery has no level, player, live inventory or network connection. */
final class DemoItems {
    static final String[] NAMES={"Клинок прилива","Реактивные ботинки","Посох отзвуков","Фонарь углей","Лук северного ветра","Аметист","Алмаз","Железный слиток","Золотой слиток","Палка","Редстоун","Лазурит","Изумруд","Уголь","Медный слиток","Перо","Лечебная трава","Яблоко","Дубовые доски","Булыжник","Железная кирка","Железный топор","Факел","Зелье исцеления","Книга чар"};
    final int[] ids=new int[46],qty=new int[46];
    String output;
    int round;
    int focus=-1;
    DemoItems(int mode){
        Arrays.fill(ids,-1);
        int[] bag={7,8,14,6,12,11,10,5,-1,18,19,9,13,-1,15,16,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,-1,20,21,2,4,-1,22,17,23,24};
        int[] counts={24,12,18,7,3,28,56,11,0,32,64,16,42,0,5,8,0,0,0,0,0,0,0,0,0,0,0,1,1,1,1,0,32,6,1,1};
        System.arraycopy(bag,0,ids,10,36);System.arraycopy(counts,0,qty,10,36);
        if(mode==0)recipe(0);else put(1,mode==1?1:3,1);
    }
    void put(int slot,int id,int count){ids[slot]=id;qty[slot]=id<0?0:count;}
    void recipe(int id){
        int[] grid=switch(id){
            case 1->new int[]{14,-1,14,7,-1,7,10,-1,10};
            case 2->new int[]{-1,5,-1,-1,8,-1,-1,9,-1};
            case 3->new int[]{-1,14,-1,14,22,14,-1,14,-1};
            case 22->new int[]{-1,13,-1,-1,9,-1,-1,-1,-1};
            default->new int[]{-1,6,-1,8,6,8,-1,9,-1};
        };
        for(int i=0;i<9;i++)put(i+1,grid[i],1);
        put(0,id,id==22?4:1);output=NAMES[id];focus=-1;
    }
    void clear(){
        for(int i=1;i<=9;i++)if(ids[i]>=0&&store(ids[i],1))put(i,-1,0);
        put(0,-1,0);output=null;focus=-1;
    }
    boolean store(int id,int n){
        for(int i=10;i<46;i++)if(ids[i]==id&&id>4&&qty[i]+n<=64){qty[i]+=n;return true;}
        for(int i=10;i<46;i++)if(ids[i]<0){put(i,id,n);return true;}
        return false;
    }
    boolean move(int slot,int mode){
        if(slot<10){
            if(ids[slot]<0){focus=slot;return false;}
            if(!store(ids[slot],1))return false;
            put(slot,-1,0);
        } else {
            int id=ids[slot];
            if(id<0||mode==1&&id>4&&id!=16)return false;
            int dest=mode==0?focus:1;
            if(dest<1)for(int i=1;i<=9;i++)if(ids[i]<0){dest=i;break;}
            if(dest<1)return false;
            int old=ids[dest];
            if(old>=0&&!store(old,1))return false;
            put(dest,id,1);if(--qty[slot]==0)put(slot,-1,0);
        }
        focus=-1;output=null;put(0,-1,0);return true;
    }
    String[] choices(boolean decon){
        if(decon)return round%2==0?new String[]{"Сердце пламени","Медная оправа","Осколок линзы"}:
                new String[]{"Солнечный фитиль","Жаркий уголь","Золотой отражатель"};
        return round%2==0?new String[]{"Посох прилива","Светоч глубин","Северный клинок"}:
                new String[]{"Лук рассвета","Сапоги ветра","Зелье тумана"};
    }
    void create(boolean decon,int selected){
        output=choices(decon)[selected];
        int[][] idsByRound=decon?new int[][]{{10,14,6},{15,13,8}}:new int[][]{{2,3,0},{4,1,23}};
        put(0,idsByRound[round%2][selected],1);
    }
}
