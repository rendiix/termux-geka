package com.termux.view;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/**
 * Draws crisp vector box-drawing, block-element, sextant, and Powerline glyphs directly
 * onto a {@link Canvas} without relying on font coverage or subpixel glyph alignment.
 */
final class TerminalGeometryRenderer {

    private final Path mGeometryPath = new Path();
    private final Paint mGeometryPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    TerminalGeometryRenderer() {
        mGeometryPaint.setStyle(Paint.Style.FILL);
        mGeometryPaint.setAntiAlias(true);
    }

    static boolean isHandledBoxDrawingChar(int cp) {
        if (cp >= 0x2580 && cp <= 0x259F) return true;
        if (cp >= 0x256D && cp <= 0x257F) return true;
        if (cp >= 0x2504 && cp <= 0x250B) return true;
        if (cp >= 0x254C && cp <= 0x254F) return true;
        switch (cp) {
            case 0x2500: case 0x2501:
            case 0x2502: case 0x2503:
            case 0x250C: case 0x250F:
            case 0x2510: case 0x2513:
            case 0x2514: case 0x2517:
            case 0x2518: case 0x251B:
            case 0x251C: case 0x2523:
            case 0x2524: case 0x252B:
            case 0x252C: case 0x2533:
            case 0x2534: case 0x253B:
            case 0x253C: case 0x254B:
            case 0x2550: case 0x2551:
            case 0x2554: case 0x2557:
            case 0x255A: case 0x255D:
            case 0x2560: case 0x2563:
            case 0x2566: case 0x2569:
            case 0x256C:
                return true;
            default:
                return false;
        }
    }

    static boolean isGeometricChar(int cp) {
        return isHandledBoxDrawingChar(cp)
            || (cp >= 0x2800 && cp <= 0x28FF)
            || (cp >= 0xE0B0 && cp <= 0xE0BF)
            || (cp >= 0x1FB00 && cp <= 0x1FB3B);
    }

    boolean tryDrawGeometric(Canvas canvas, char[] text, int startCharIndex, int runWidthChars,
                             int runWidthColumns, float left, float top, float right, float bottom,
                             int color, Paint boxFillPaint, int fontLineSpacing) {
        int endCharIndex = startCharIndex + runWidthChars;
        int colCount = 0;
        for (int idx = startCharIndex; idx < endCharIndex; ) {
            int cp = Character.codePointAt(text, idx, endCharIndex);
            if (!isGeometricChar(cp)) return false;
            idx += Character.charCount(cp);
            colCount++;
        }
        if (colCount <= 0) return false;

        boxFillPaint.setColor(color);
        mGeometryPaint.setColor(color);
        float cellW = (right - left) / Math.max(1, runWidthColumns > 0 ? runWidthColumns : colCount);
        float midY = (top + bottom) / 2f;
        float strokeW = Math.max(1.5f, fontLineSpacing * 0.08f);
        float halfStroke = strokeW * 0.5f;
        float heavyHalfStroke = Math.max(halfStroke + 0.75f, strokeW * 0.9f);
        float doubleOffset = strokeW * 1.5f;

        int i = 0;
        for (int idx = startCharIndex; idx < endCharIndex; i++) {
            int cp = Character.codePointAt(text, idx, endCharIndex);
            int charStep = Character.charCount(cp);
            float cLeft = Math.round(left + i * cellW);
            float cRight = Math.round(left + (i + 1) * cellW);
            float spanW = Math.max(1f, cRight - cLeft);
            float midX = Math.round(cLeft + spanW * 0.5f);

            if (cp >= 0x1FB00 && cp <= 0x1FB3B) {
                int sextantIdx = cp - 0x1FB00;
                int mask = sextantIdx + 1;
                if (mask >= 21) mask++;
                if (mask >= 42) mask++;
                float y1 = Math.round(top + (bottom - top) / 3f);
                float y2 = Math.round(top + 2f * (bottom - top) / 3f);
                if ((mask & 1) != 0) canvas.drawRect(cLeft, top, midX, y1, boxFillPaint);
                if ((mask & 2) != 0) canvas.drawRect(midX, top, cRight, y1, boxFillPaint);
                if ((mask & 4) != 0) canvas.drawRect(cLeft, y1, midX, y2, boxFillPaint);
                if ((mask & 8) != 0) canvas.drawRect(midX, y1, cRight, y2, boxFillPaint);
                if ((mask & 16) != 0) canvas.drawRect(cLeft, y2, midX, bottom, boxFillPaint);
                if ((mask & 32) != 0) canvas.drawRect(midX, y2, cRight, bottom, boxFillPaint);
                idx += charStep;
                continue;
            }

            if (cp >= 0x2800 && cp <= 0x28FF) {
                int mask = cp - 0x2800;
                if (mask != 0) {
                    float cellH = bottom - top;
                    float dotW = Math.max(1.5f, Math.min(spanW * 0.34f, cellH * 0.17f));
                    float dotH = dotW;
                    float[] colX = {
                        cLeft + spanW * 0.25f - dotW * 0.5f,
                        cLeft + spanW * 0.75f - dotW * 0.5f
                    };
                    float[] rowY = {
                        top + cellH * 0.125f - dotH * 0.5f,
                        top + cellH * 0.375f - dotH * 0.5f,
                        top + cellH * 0.625f - dotH * 0.5f,
                        top + cellH * 0.875f - dotH * 0.5f
                    };
                    final int[] bitMasks = { 0x01, 0x02, 0x04, 0x40, 0x08, 0x10, 0x20, 0x80 };
                    for (int b = 0; b < 8; b++) {
                        if ((mask & bitMasks[b]) != 0) {
                            float dx = colX[b / 4];
                            float dy = rowY[b % 4];
                            canvas.drawRect(dx, dy, dx + dotW, dy + dotH, boxFillPaint);
                        }
                    }
                }
                idx += charStep;
                continue;
            }

            if (cp >= 0x2580 && cp <= 0x259F) {
                float cellH = bottom - top;
                if (cp == 0x2588) { // Full block █
                    int nextIdx = idx + charStep;
                    int nextCol = i + 1;
                    while (nextIdx < endCharIndex && text[nextIdx] == 0x2588) {
                        nextIdx++;
                        nextCol++;
                    }
                    canvas.drawRect(cLeft, top, Math.round(left + nextCol * cellW), bottom, boxFillPaint);
                    i = nextCol - 1;
                    idx = nextIdx;
                    continue;
                } else if (cp == 0x2580) { // Upper half ▀
                    int nextIdx = idx + charStep;
                    int nextCol = i + 1;
                    while (nextIdx < endCharIndex && text[nextIdx] == 0x2580) {
                        nextIdx++;
                        nextCol++;
                    }
                    canvas.drawRect(cLeft, top, Math.round(left + nextCol * cellW), Math.round(midY), boxFillPaint);
                    i = nextCol - 1;
                    idx = nextIdx;
                    continue;
                } else if (cp == 0x2584) { // Lower half ▄
                    int nextIdx = idx + charStep;
                    int nextCol = i + 1;
                    while (nextIdx < endCharIndex && text[nextIdx] == 0x2584) {
                        nextIdx++;
                        nextCol++;
                    }
                    canvas.drawRect(cLeft, Math.round(midY), Math.round(left + nextCol * cellW), bottom, boxFillPaint);
                    i = nextCol - 1;
                    idx = nextIdx;
                    continue;
                } else if (cp == 0x258C) { // Left half ▌
                    canvas.drawRect(cLeft, top, midX, bottom, boxFillPaint);
                } else if (cp == 0x2590) { // Right half ▐
                    canvas.drawRect(midX, top, cRight, bottom, boxFillPaint);
                } else if (cp >= 0x2581 && cp <= 0x2587) {
                    float h = cellH * (cp - 0x2580) / 8f;
                    canvas.drawRect(cLeft, bottom - h, cRight, bottom, boxFillPaint);
                } else if (cp >= 0x2589 && cp <= 0x258F) {
                    float w = spanW * (0x2590 - cp) / 8f;
                    canvas.drawRect(cLeft, top, cLeft + w, bottom, boxFillPaint);
                } else if (cp >= 0x2591 && cp <= 0x2593) {
                    int nextIdx = idx + charStep;
                    int nextCol = i + 1;
                    while (nextIdx < endCharIndex && text[nextIdx] == cp) {
                        nextIdx++;
                        nextCol++;
                    }
                    int baseAlpha = (color >>> 24) & 0xFF;
                    int shadeAlpha = (cp == 0x2591) ? (baseAlpha / 4)
                        : ((cp == 0x2592) ? (baseAlpha / 2) : ((baseAlpha * 3) / 4));
                    boxFillPaint.setColor((color & 0x00FFFFFF) | (shadeAlpha << 24));
                    canvas.drawRect(cLeft, top, Math.round(left + nextCol * cellW), bottom, boxFillPaint);
                    boxFillPaint.setColor(color);
                    i = nextCol - 1;
                    idx = nextIdx;
                    continue;
                } else if (cp == 0x2594) { // Upper one eighth block ▔
                    canvas.drawRect(cLeft, top, cRight, top + cellH / 8f, boxFillPaint);
                } else if (cp == 0x2595) { // Right one eighth block ▕
                    canvas.drawRect(cRight - spanW / 8f, top, cRight, bottom, boxFillPaint);
                } else {
                    // 0x2596..0x259F: 2x2 Quadrant blocks (TL=1, TR=2, BL=4, BR=8)
                    int qMask;
                    switch (cp) {
                        case 0x2596: qMask = 4; break;      // ▖
                        case 0x2597: qMask = 8; break;      // ▗
                        case 0x2598: qMask = 1; break;      // ▘
                        case 0x2599: qMask = 1 | 4 | 8; break; // ▙
                        case 0x259A: qMask = 1 | 8; break;  // ▚
                        case 0x259B: qMask = 1 | 2 | 4; break; // ▛
                        case 0x259C: qMask = 1 | 2 | 8; break; // ▜
                        case 0x259D: qMask = 2; break;      // ▝
                        case 0x259E: qMask = 2 | 4; break;  // ▞
                        case 0x259F: qMask = 2 | 4 | 8; break; // ▟
                        default: qMask = 15; break;
                    }
                    float snapMidY = Math.round(midY);
                    if ((qMask & 1) != 0) canvas.drawRect(cLeft, top, midX, snapMidY, boxFillPaint);
                    if ((qMask & 2) != 0) canvas.drawRect(midX, top, cRight, snapMidY, boxFillPaint);
                    if ((qMask & 4) != 0) canvas.drawRect(cLeft, snapMidY, midX, bottom, boxFillPaint);
                    if ((qMask & 8) != 0) canvas.drawRect(midX, snapMidY, cRight, bottom, boxFillPaint);
                }
                idx += charStep;
                continue;
            }

            if (cp >= 0x2800 && cp <= 0x28FF) {
                int mask = cp - 0x2800;
                if (mask != 0) {
                    float cellH = bottom - top;
                    float dotW = Math.max(1.5f, Math.min(spanW * 0.34f, cellH * 0.17f));
                    float dotH = dotW;
                    float[] colX = {
                        cLeft + spanW * 0.25f - dotW * 0.5f,
                        cLeft + spanW * 0.75f - dotW * 0.5f
                    };
                    float[] rowY = {
                        top + cellH * 0.125f - dotH * 0.5f,
                        top + cellH * 0.375f - dotH * 0.5f,
                        top + cellH * 0.625f - dotH * 0.5f,
                        top + cellH * 0.875f - dotH * 0.5f
                    };
                    final int[] bitMasks = { 0x01, 0x02, 0x04, 0x40, 0x08, 0x10, 0x20, 0x80 };
                    for (int b = 0; b < 8; b++) {
                        if ((mask & bitMasks[b]) != 0) {
                            float dx = colX[b / 4];
                            float dy = rowY[b % 4];
                            canvas.drawRect(dx, dy, dx + dotW, dy + dotH, boxFillPaint);
                        }
                    }
                }
                idx += charStep;
                continue;
            }

            if (cp == 0xE0B0) { //  Right solid triangle
                float baseLeft = Math.max(0f, cLeft - 0.5f);
                mGeometryPaint.setStyle(Paint.Style.FILL);
                mGeometryPath.rewind();
                mGeometryPath.moveTo(baseLeft, top);
                mGeometryPath.lineTo(cLeft, top);
                mGeometryPath.lineTo(cRight, midY);
                mGeometryPath.lineTo(cLeft, bottom);
                mGeometryPath.lineTo(baseLeft, bottom);
                mGeometryPath.close();
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0B2) { //  Left solid triangle
                float baseRight = cRight + 0.5f;
                mGeometryPaint.setStyle(Paint.Style.FILL);
                mGeometryPath.rewind();
                mGeometryPath.moveTo(baseRight, top);
                mGeometryPath.lineTo(cRight, top);
                mGeometryPath.lineTo(cLeft, midY);
                mGeometryPath.lineTo(cRight, bottom);
                mGeometryPath.lineTo(baseRight, bottom);
                mGeometryPath.close();
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0B1) { //  Right chevron
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                mGeometryPath.rewind();
                mGeometryPath.moveTo(cLeft, top);
                mGeometryPath.lineTo(cRight, midY);
                mGeometryPath.lineTo(cLeft, bottom);
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0B3) { //  Left chevron
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                mGeometryPath.rewind();
                mGeometryPath.moveTo(cRight, top);
                mGeometryPath.lineTo(cLeft, midY);
                mGeometryPath.lineTo(cRight, bottom);
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0B4) { //  Right rounded solid
                float baseLeft = Math.max(0f, cLeft - 0.5f);
                mGeometryPaint.setStyle(Paint.Style.FILL);
                mGeometryPath.rewind();
                mGeometryPath.moveTo(baseLeft, top);
                mGeometryPath.lineTo(cLeft, top);
                mGeometryPath.arcTo(cLeft - spanW, top, cRight, bottom, -90, 180, false);
                mGeometryPath.lineTo(baseLeft, bottom);
                mGeometryPath.close();
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0B5) { //  Right rounded thin
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                mGeometryPath.rewind();
                mGeometryPath.arcTo(cLeft - spanW, top, cRight, bottom, -90, 180, false);
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0B6) { //  Left rounded solid
                float baseRight = cRight + 0.5f;
                mGeometryPaint.setStyle(Paint.Style.FILL);
                mGeometryPath.rewind();
                mGeometryPath.moveTo(baseRight, bottom);
                mGeometryPath.lineTo(cRight, bottom);
                mGeometryPath.arcTo(cLeft, top, cRight + spanW, bottom, 90, 180, false);
                mGeometryPath.lineTo(baseRight, top);
                mGeometryPath.close();
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0B7) { //  Left rounded thin
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                mGeometryPath.rewind();
                mGeometryPath.arcTo(cLeft, top, cRight + spanW, bottom, 90, 180, false);
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0B8) { //  Lower-left solid triangle
                float baseLeft = Math.max(0f, cLeft - 0.5f);
                mGeometryPaint.setStyle(Paint.Style.FILL);
                mGeometryPath.rewind();
                mGeometryPath.moveTo(baseLeft, top);
                mGeometryPath.lineTo(cLeft, top);
                mGeometryPath.lineTo(cRight, bottom);
                mGeometryPath.lineTo(baseLeft, bottom);
                mGeometryPath.close();
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0B9 || cp == 0xE0BF) { //   Diagonal backslash thin
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                canvas.drawLine(cLeft, top, cRight, bottom, mGeometryPaint);
            } else if (cp == 0xE0BA) { //  Lower-right solid triangle
                float baseRight = cRight + 0.5f;
                mGeometryPaint.setStyle(Paint.Style.FILL);
                mGeometryPath.rewind();
                mGeometryPath.moveTo(baseRight, top);
                mGeometryPath.lineTo(cRight, top);
                mGeometryPath.lineTo(cLeft, bottom);
                mGeometryPath.lineTo(baseRight, bottom);
                mGeometryPath.close();
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0BB || cp == 0xE0BD) { //   Diagonal slash thin
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                canvas.drawLine(cLeft, bottom, cRight, top, mGeometryPaint);
            } else if (cp == 0xE0BC) { //  Upper-left solid triangle
                float baseLeft = Math.max(0f, cLeft - 0.5f);
                mGeometryPaint.setStyle(Paint.Style.FILL);
                mGeometryPath.rewind();
                mGeometryPath.moveTo(baseLeft, top);
                mGeometryPath.lineTo(cRight, top);
                mGeometryPath.lineTo(cLeft, bottom);
                mGeometryPath.lineTo(baseLeft, bottom);
                mGeometryPath.close();
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0xE0BE) { //  Upper-right solid triangle
                float baseRight = cRight + 0.5f;
                mGeometryPaint.setStyle(Paint.Style.FILL);
                mGeometryPath.rewind();
                mGeometryPath.moveTo(cLeft, top);
                mGeometryPath.lineTo(baseRight, top);
                mGeometryPath.lineTo(baseRight, bottom);
                mGeometryPath.lineTo(cRight, bottom);
                mGeometryPath.close();
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0x2500 || cp == 0x2501) { // ─ ━
                float hs = (cp == 0x2501) ? heavyHalfStroke : halfStroke;
                int nextIdx = idx + charStep;
                int nextCol = i + 1;
                while (nextIdx < endCharIndex && text[nextIdx] == cp) {
                    nextIdx++;
                    nextCol++;
                }
                canvas.drawRect(cLeft, midY - hs, Math.round(left + nextCol * cellW), midY + hs, boxFillPaint);
                i = nextCol - 1;
                idx = nextIdx;
                continue;
            } else if (cp == 0x2502 || cp == 0x2503) { // │ ┃
                float hs = (cp == 0x2503) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(midX - hs, top, midX + hs, bottom, boxFillPaint);
            } else if (cp == 0x250C || cp == 0x250F) { // ┌ ┏
                float hs = (cp == 0x250F) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(midX - hs, midY - hs, cRight, midY + hs, boxFillPaint);
                canvas.drawRect(midX - hs, midY - hs, midX + hs, bottom, boxFillPaint);
            } else if (cp == 0x2510 || cp == 0x2513) { // ┐ ┓
                float hs = (cp == 0x2513) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(cLeft, midY - hs, midX + hs, midY + hs, boxFillPaint);
                canvas.drawRect(midX - hs, midY - hs, midX + hs, bottom, boxFillPaint);
            } else if (cp == 0x2514 || cp == 0x2517) { // └ ┗
                float hs = (cp == 0x2517) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(midX - hs, top, midX + hs, midY + hs, boxFillPaint);
                canvas.drawRect(midX - hs, midY - hs, cRight, midY + hs, boxFillPaint);
            } else if (cp == 0x2518 || cp == 0x251B) { // ┘ ┛
                float hs = (cp == 0x251B) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(midX - hs, top, midX + hs, midY + hs, boxFillPaint);
                canvas.drawRect(cLeft, midY - hs, midX + hs, midY + hs, boxFillPaint);
            } else if (cp == 0x251C || cp == 0x2523) { // ├ ┣
                float hs = (cp == 0x2523) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(midX - hs, top, midX + hs, bottom, boxFillPaint);
                canvas.drawRect(midX, midY - hs, cRight, midY + hs, boxFillPaint);
            } else if (cp == 0x2524 || cp == 0x252B) { // ┤ ┫
                float hs = (cp == 0x252B) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(midX - hs, top, midX + hs, bottom, boxFillPaint);
                canvas.drawRect(cLeft, midY - hs, midX, midY + hs, boxFillPaint);
            } else if (cp == 0x252C || cp == 0x2533) { // ┬ ┳
                float hs = (cp == 0x2533) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(cLeft, midY - hs, cRight, midY + hs, boxFillPaint);
                canvas.drawRect(midX - hs, midY, midX + hs, bottom, boxFillPaint);
            } else if (cp == 0x2534 || cp == 0x253B) { // ┴ ┻
                float hs = (cp == 0x253B) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(cLeft, midY - hs, cRight, midY + hs, boxFillPaint);
                canvas.drawRect(midX - hs, top, midX + hs, midY, boxFillPaint);
            } else if (cp == 0x253C || cp == 0x254B) { // ┼ ╋
                float hs = (cp == 0x254B) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(cLeft, midY - hs, cRight, midY + hs, boxFillPaint);
                canvas.drawRect(midX - hs, top, midX + hs, bottom, boxFillPaint);
            } else if (cp == 0x2550) { // ═ double horizontal
                int nextIdx = idx + charStep;
                int nextCol = i + 1;
                while (nextIdx < endCharIndex && text[nextIdx] == 0x2550) {
                    nextIdx++;
                    nextCol++;
                }
                float spanRight = Math.round(left + nextCol * cellW);
                canvas.drawRect(cLeft, midY - doubleOffset - halfStroke, spanRight, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(cLeft, midY + doubleOffset - halfStroke, spanRight, midY + doubleOffset + halfStroke, boxFillPaint);
                i = nextCol - 1;
                idx = nextIdx;
                continue;
            } else if (cp == 0x2551) { // ║ double vertical
                canvas.drawRect(midX - doubleOffset - halfStroke, top, midX - doubleOffset + halfStroke, bottom, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, top, midX + doubleOffset + halfStroke, bottom, boxFillPaint);
            } else if (cp == 0x2554) { // ╔ double top-left
                canvas.drawRect(midX - doubleOffset - halfStroke, midY - doubleOffset - halfStroke, cRight, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY + doubleOffset - halfStroke, cRight, midY + doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX - doubleOffset - halfStroke, midY - doubleOffset - halfStroke, midX - doubleOffset + halfStroke, bottom, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY + doubleOffset - halfStroke, midX + doubleOffset + halfStroke, bottom, boxFillPaint);
            } else if (cp == 0x2557) { // ╗ double top-right
                canvas.drawRect(cLeft, midY - doubleOffset - halfStroke, midX + doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(cLeft, midY + doubleOffset - halfStroke, midX - doubleOffset + halfStroke, midY + doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY - doubleOffset - halfStroke, midX + doubleOffset + halfStroke, bottom, boxFillPaint);
                canvas.drawRect(midX - doubleOffset - halfStroke, midY + doubleOffset - halfStroke, midX - doubleOffset + halfStroke, bottom, boxFillPaint);
            } else if (cp == 0x255A) { // ╚ double bottom-left
                canvas.drawRect(midX - doubleOffset - halfStroke, top, midX - doubleOffset + halfStroke, midY + doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, top, midX + doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY - doubleOffset - halfStroke, cRight, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX - doubleOffset - halfStroke, midY + doubleOffset - halfStroke, cRight, midY + doubleOffset + halfStroke, boxFillPaint);
            } else if (cp == 0x255D) { // ╝ double bottom-right
                canvas.drawRect(midX + doubleOffset - halfStroke, top, midX + doubleOffset + halfStroke, midY + doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX - doubleOffset - halfStroke, top, midX - doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(cLeft, midY - doubleOffset - halfStroke, midX - doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(cLeft, midY + doubleOffset - halfStroke, midX + doubleOffset + halfStroke, midY + doubleOffset + halfStroke, boxFillPaint);
            } else if (cp == 0x2560) { // ╠ double vertical & right
                canvas.drawRect(midX - doubleOffset - halfStroke, top, midX - doubleOffset + halfStroke, bottom, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, top, midX + doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY + doubleOffset - halfStroke, midX + doubleOffset + halfStroke, bottom, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY - doubleOffset - halfStroke, cRight, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY + doubleOffset - halfStroke, cRight, midY + doubleOffset + halfStroke, boxFillPaint);
            } else if (cp == 0x2563) { // ╣ double vertical & left
                canvas.drawRect(midX + doubleOffset - halfStroke, top, midX + doubleOffset + halfStroke, bottom, boxFillPaint);
                canvas.drawRect(midX - doubleOffset - halfStroke, top, midX - doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX - doubleOffset - halfStroke, midY + doubleOffset - halfStroke, midX - doubleOffset + halfStroke, bottom, boxFillPaint);
                canvas.drawRect(cLeft, midY - doubleOffset - halfStroke, midX - doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(cLeft, midY + doubleOffset - halfStroke, midX - doubleOffset + halfStroke, midY + doubleOffset + halfStroke, boxFillPaint);
            } else if (cp == 0x2566) { // ╦ double horizontal & down
                canvas.drawRect(cLeft, midY - doubleOffset - halfStroke, cRight, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(cLeft, midY + doubleOffset - halfStroke, midX - doubleOffset + halfStroke, midY + doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY + doubleOffset - halfStroke, cRight, midY + doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX - doubleOffset - halfStroke, midY + doubleOffset - halfStroke, midX - doubleOffset + halfStroke, bottom, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY + doubleOffset - halfStroke, midX + doubleOffset + halfStroke, bottom, boxFillPaint);
            } else if (cp == 0x2569) { // ╩ double horizontal & up
                canvas.drawRect(cLeft, midY + doubleOffset - halfStroke, cRight, midY + doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(cLeft, midY - doubleOffset - halfStroke, midX - doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY - doubleOffset - halfStroke, cRight, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX - doubleOffset - halfStroke, top, midX - doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, top, midX + doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
            } else if (cp == 0x256C) { // ╬ double cross
                canvas.drawRect(cLeft, midY - doubleOffset - halfStroke, midX - doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY - doubleOffset - halfStroke, cRight, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(cLeft, midY + doubleOffset - halfStroke, midX - doubleOffset + halfStroke, midY + doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY + doubleOffset - halfStroke, cRight, midY + doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX - doubleOffset - halfStroke, top, midX - doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, top, midX + doubleOffset + halfStroke, midY - doubleOffset + halfStroke, boxFillPaint);
                canvas.drawRect(midX - doubleOffset - halfStroke, midY + doubleOffset - halfStroke, midX - doubleOffset + halfStroke, bottom, boxFillPaint);
                canvas.drawRect(midX + doubleOffset - halfStroke, midY + doubleOffset - halfStroke, midX + doubleOffset + halfStroke, bottom, boxFillPaint);
            } else if (cp == 0x256D) { // ╭ rounded top-left
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                float r = Math.min(spanW, bottom - top) * 0.45f;
                mGeometryPath.rewind();
                mGeometryPath.moveTo(midX, bottom);
                mGeometryPath.lineTo(midX, midY + r);
                mGeometryPath.arcTo(midX, midY, midX + 2f * r, midY + 2f * r, 180f, 90f, false);
                mGeometryPath.lineTo(cRight, midY);
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0x256E) { // ╮ rounded top-right
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                float r = Math.min(spanW, bottom - top) * 0.45f;
                mGeometryPath.rewind();
                mGeometryPath.moveTo(cLeft, midY);
                mGeometryPath.lineTo(midX - r, midY);
                mGeometryPath.arcTo(midX - 2f * r, midY, midX, midY + 2f * r, 270f, 90f, false);
                mGeometryPath.lineTo(midX, bottom);
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0x256F) { // ╯ rounded bottom-right
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                float r = Math.min(spanW, bottom - top) * 0.45f;
                mGeometryPath.rewind();
                mGeometryPath.moveTo(midX, top);
                mGeometryPath.lineTo(midX, midY - r);
                mGeometryPath.arcTo(midX - 2f * r, midY - 2f * r, midX, midY, 0f, 90f, false);
                mGeometryPath.lineTo(cLeft, midY);
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0x2570) { // ╰ rounded bottom-left
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                float r = Math.min(spanW, bottom - top) * 0.45f;
                mGeometryPath.rewind();
                mGeometryPath.moveTo(midX, top);
                mGeometryPath.lineTo(midX, midY - r);
                mGeometryPath.arcTo(midX, midY - 2f * r, midX + 2f * r, midY, 180f, -90f, false);
                mGeometryPath.lineTo(cRight, midY);
                canvas.drawPath(mGeometryPath, mGeometryPaint);
            } else if (cp == 0x2571) { // ╱
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                canvas.drawLine(cLeft, bottom, cRight, top, mGeometryPaint);
            } else if (cp == 0x2572) { // ╲
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                canvas.drawLine(cLeft, top, cRight, bottom, mGeometryPaint);
            } else if (cp == 0x2573) { // ╳
                mGeometryPaint.setStyle(Paint.Style.STROKE);
                mGeometryPaint.setStrokeWidth(strokeW);
                canvas.drawLine(cLeft, bottom, cRight, top, mGeometryPaint);
                canvas.drawLine(cLeft, top, cRight, bottom, mGeometryPaint);
            } else if (cp == 0x2574 || cp == 0x2578) { // ╴ ╸
                float hs = (cp == 0x2578) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(cLeft, midY - hs, midX, midY + hs, boxFillPaint);
            } else if (cp == 0x2575 || cp == 0x2579) { // ╵ ╹
                float hs = (cp == 0x2579) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(midX - hs, top, midX + hs, midY, boxFillPaint);
            } else if (cp == 0x2576 || cp == 0x257A) { // ╶ ╺
                float hs = (cp == 0x257A) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(midX, midY - hs, cRight, midY + hs, boxFillPaint);
            } else if (cp == 0x2577 || cp == 0x257B) { // ╷ ╻
                float hs = (cp == 0x257B) ? heavyHalfStroke : halfStroke;
                canvas.drawRect(midX - hs, midY, midX + hs, bottom, boxFillPaint);
            } else if (cp == 0x257C) { // ╼ light left, heavy right
                canvas.drawRect(cLeft, midY - halfStroke, midX, midY + halfStroke, boxFillPaint);
                canvas.drawRect(midX, midY - heavyHalfStroke, cRight, midY + heavyHalfStroke, boxFillPaint);
            } else if (cp == 0x257E) { // ╾ heavy left, light right
                canvas.drawRect(cLeft, midY - heavyHalfStroke, midX, midY + heavyHalfStroke, boxFillPaint);
                canvas.drawRect(midX, midY - halfStroke, cRight, midY + halfStroke, boxFillPaint);
            } else if (cp == 0x257D) { // ╽ light up, heavy down
                canvas.drawRect(midX - halfStroke, top, midX + halfStroke, midY, boxFillPaint);
                canvas.drawRect(midX - heavyHalfStroke, midY, midX + heavyHalfStroke, bottom, boxFillPaint);
            } else if (cp == 0x257F) { // ╿ heavy up, light down
                canvas.drawRect(midX - heavyHalfStroke, top, midX + heavyHalfStroke, midY, boxFillPaint);
                canvas.drawRect(midX - halfStroke, midY, midX + halfStroke, bottom, boxFillPaint);
            } else if (cp == 0x2504 || cp == 0x2505 || cp == 0x2508 || cp == 0x2509 || cp == 0x254C || cp == 0x254D) {
                int dashes = (cp == 0x2504 || cp == 0x2505) ? 3 : ((cp == 0x2508 || cp == 0x2509) ? 4 : 2);
                float hs = ((cp & 1) == 1) ? heavyHalfStroke : halfStroke;
                float segStep = spanW / dashes;
                float dashLen = Math.max(1f, segStep * 0.65f);
                float startOff = (segStep - dashLen) * 0.5f;
                for (int d = 0; d < dashes; d++) {
                    float x0 = cLeft + d * segStep + startOff;
                    canvas.drawRect(x0, midY - hs, x0 + dashLen, midY + hs, boxFillPaint);
                }
            } else if (cp == 0x2506 || cp == 0x2507 || cp == 0x250A || cp == 0x250B || cp == 0x254E || cp == 0x254F) {
                int dashes = (cp == 0x2506 || cp == 0x2507) ? 3 : ((cp == 0x250A || cp == 0x250B) ? 4 : 2);
                float hs = ((cp & 1) == 1) ? heavyHalfStroke : halfStroke;
                float cellH = bottom - top;
                float segStep = cellH / dashes;
                float dashLen = Math.max(1f, segStep * 0.65f);
                float startOff = (segStep - dashLen) * 0.5f;
                for (int d = 0; d < dashes; d++) {
                    float y0 = top + d * segStep + startOff;
                    canvas.drawRect(midX - hs, y0, midX + hs, y0 + dashLen, boxFillPaint);
                }
            } else {
                return false;
            }
            idx += charStep;
        }
        return true;
    }
}
