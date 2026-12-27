package dev.minecome.terrain;

import java.util.List;

/** Immutable collision geometry with one host-to-Minecraft coordinate anchor. */
public interface GroundSurface {
    String run();
    String sourceKind();
    String sha256();
    double centerX();
    double centerY();
    double centerZ();
    List<GroundPatch.Point> points();
    List<GroundPatch.Slab> slabs();
    List<GroundPatch.Cell> cells();
    /** Conservative horizontal queries, in metres. Fixed diagnostic surfaces are small
     * enough to return in full. Explore returns the admitted tiles touching the square. */
    default List<GroundPatch.Slab> slabsNear(double x,double z,int radius){return slabs();}
    default List<GroundPatch.Cell> cellsNear(double x,double z,int radius){return cells();}
    /** First install owns the whole fixed surface. Incremental surfaces expose only their latest tile. */
    default List<GroundPatch.Cell> addedCells(){return cells();}
    double heightAt(double x,double z);
    double groundForFeet(double x,double z,double radius);
    boolean containsFeet(double x,double z,double margin);
    boolean wide();
    default boolean corridor(){return false;}
}
