#include "PluginEditor.h"

using namespace BowottoColours;

//==============================================================================
// One spec for every knob label on the face, main page and pedal panel alike.
// Before this existed the MAIN labels were 11.5 pt and the pedal labels 10.5 pt
// with no tracking on either — two type specs for one role (family audit,
// 10 Oct 2026). Tracking 1.2 is the family's small-label value: enough to read
// as engraved at four or five characters without pulling a word apart.
// NB function-local static, not a file-scope object: a juce::Font constructed
// at static-init time runs before ScopedJuceInitialiser_GUI and aborts in the
// typeface cache ("mutex lock failed") before main() — BowottoSnapshot found it
// on the first render after this constant was added.
static const juce::Font& knobLabelFont()
{
    static const juce::Font f { juce::FontOptions (11.0f, juce::Font::bold) };
    return f;
}

static constexpr float   kKnobLabelTracking = 1.2f;

// The footer strip's height. The family paints no footer FILL — the Toa and the
// Vulture both declare a `footer` colour and never use it (grep -c = 0 in both);
// what they actually draw is bare chassis plus an accent hairline at the footer
// line. 26 px is the band Bowotto used to fill, kept so nothing above it moves.
static constexpr float   kFooterH = 26.0f;

//==============================================================================
// NEON DIVE — the face Corey picked on 19 Dec 2026 (look 11 of the 18 in
// design/fable-pass-2026-12-17). A dark brick wall, every heading and the
// title bent out of neon tube, the panels black glass on chrome standoffs,
// and the knobs neon rings. The family is still there underneath: the glow
// arcs, the scale dots, amber for the fuzz half and violet for the strings.
namespace neon
{
using Ed = TheBowottoAudioProcessorEditor;

static juce::Font font (const juce::String& face, float size, int style)
{
    return juce::Font (juce::FontOptions (face, size, style));
}

static float textWidth (const juce::Font& f, const juce::String& t, float tracking)
{
    return juce::GlyphArrangement::getStringWidth (f, t) + tracking * (float) juce::jmax (0, t.length() - 1);
}

static juce::Path textPath (const juce::Font& f, const juce::String& t, float x, float baseline, float tracking = 0.0f)
{
    juce::GlyphArrangement ga;
    if (tracking <= 0.0f)
        ga.addLineOfText (f, t, x, baseline);
    else
        for (int i = 0; i < t.length(); ++i)
        {
            const auto ch = t.substring (i, i + 1);
            ga.addLineOfText (f, ch, x, baseline);
            x += juce::GlyphArrangement::getStringWidth (f, ch) + tracking;
        }
    juce::Path p;
    ga.createPath (p);
    return p;
}

static juce::Path textPathCentred (const juce::Font& f, const juce::String& t, juce::Point<float> c, float tracking = 0.0f)
{
    const float w = textWidth (f, t, tracking);
    return textPath (f, t, c.x - w * 0.5f, c.y + f.getAscent() * 0.36f, tracking);
}

/** A lit tube: wide faint halo, tighter glow, the coloured glass, a hot core. */
static void tube (juce::Graphics& g, const juce::Path& p, juce::Colour c, float w)
{
    const float widths[] = { w * 7.0f, w * 4.0f, w * 2.2f, w * 1.15f, w * 0.45f };
    const float alphas[] = { 0.06f, 0.12f, 0.30f, 0.95f, 0.85f };
    for (int i = 0; i < 5; ++i)
    {
        g.setColour (i == 4 ? c.interpolatedWith (juce::Colours::white, 0.75f).withAlpha (alphas[i])
                            : c.withAlpha (alphas[i]));
        g.strokePath (p, juce::PathStrokeType (widths[i], juce::PathStrokeType::curved, juce::PathStrokeType::rounded));
    }
}

/** The same tube with the power off: dull glass, no glow. */
static void tubeOff (juce::Graphics& g, const juce::Path& p, juce::Colour c, float w)
{
    g.setColour (juce::Colours::black.withAlpha (0.6f));
    g.strokePath (p, juce::PathStrokeType (w * 1.6f, juce::PathStrokeType::curved, juce::PathStrokeType::rounded),
                  juce::AffineTransform::translation (0.0f, 1.0f));
    g.setColour (c.darker (0.6f).withAlpha (0.55f));
    g.strokePath (p, juce::PathStrokeType (w * 1.15f, juce::PathStrokeType::curved, juce::PathStrokeType::rounded));
    g.setColour (juce::Colours::white.withAlpha (0.10f));
    g.strokePath (p, juce::PathStrokeType (w * 0.35f, juce::PathStrokeType::curved, juce::PathStrokeType::rounded));
}

static void speckle (juce::Graphics& g, juce::Rectangle<float> r, int seed, int count,
                     juce::Colour c, float maxAlpha, float maxR)
{
    juce::Random rng (seed);
    for (int i = 0; i < count; ++i)
    {
        const float x = r.getX() + rng.nextFloat() * r.getWidth();
        const float y = r.getY() + rng.nextFloat() * r.getHeight();
        const float rad = 0.3f + rng.nextFloat() * rng.nextFloat() * maxR;
        g.setColour (c.withAlpha (maxAlpha * rng.nextFloat()));
        g.fillEllipse (x - rad, y - rad, rad * 2.0f, rad * 2.0f);
    }
}

/** The wall, rendered once into an image — it is the most expensive thing on the face. */
static juce::Image renderWall (int w, int h)
{
    juce::Image img (juce::Image::RGB, w, h, false);
    juce::Graphics g (img);
    const juce::Rectangle<float> all (0.0f, 0.0f, (float) w, (float) h);
    g.setColour (juce::Colour (0xff121010));          // mortar
    g.fillRect (all);

    juce::Random rng (121);
    const float bw = 46.0f, bh = 17.0f;
    int row = 0;
    for (float y = -4.0f; y < (float) h; y += bh, ++row)
        for (float x = (row % 2) ? -bw * 0.5f : 0.0f; x < (float) w; x += bw)
        {
            const auto br = juce::Rectangle<float> (x + 1.0f, y + 1.0f, bw - 2.0f, bh - 2.0f);
            g.setColour (juce::Colour (0xff4a2016).interpolatedWith (juce::Colour (0xff2e140f), rng.nextFloat()));
            g.fillRect (br);
            g.setColour (juce::Colours::white.withAlpha (0.05f));
            g.fillRect (br.withHeight (1.0f));
            g.setColour (juce::Colours::black.withAlpha (0.35f));
            g.fillRect (br.withTrimmedTop (bh - 3.0f));
        }
    speckle (g, all, 122, 4000, juce::Colours::black, 0.4f, 1.0f);

    g.setColour (juce::Colours::black.withAlpha (0.55f));   // it's dark in here
    g.fillRect (all);
    return img;
}

/** Neon spill on the bricks: amber from the fuzz side, violet from the strings side. */
static void wallGlow (juce::Graphics& g, float w, float h)
{
    const juce::Rectangle<float> all (0.0f, 0.0f, w, h);
    juce::ColourGradient l (BowottoColours::amber.withAlpha (0.20f), 240.0f, 150.0f,
                            juce::Colours::transparentBlack, 520.0f, 400.0f, true);
    g.setGradientFill (l);
    g.fillRect (all);
    juce::ColourGradient r (BowottoColours::violet.withAlpha (0.22f), w - 240.0f, 150.0f,
                            juce::Colours::transparentBlack, w - 520.0f, 400.0f, true);
    g.setGradientFill (r);
    g.fillRect (all);
}

/** A black glass backboard, edge-lit in its section's colour, on chrome standoffs. */
static void glassPanel (juce::Graphics& g, juce::Rectangle<float> r, juce::Colour accent, float edgeAlpha = 0.35f)
{
    juce::Path shape;
    shape.addRoundedRectangle (r, 10.0f);
    g.setColour (juce::Colours::black.withAlpha (0.5f));
    g.fillPath (shape, juce::AffineTransform::translation (0.0f, 3.0f));
    g.setGradientFill (juce::ColourGradient (juce::Colour (0xff0d0d10), r.getX(), r.getY(),
                                             juce::Colour (0xff040405), r.getX(), r.getBottom(), false));
    g.fillPath (shape);
    {
        juce::Graphics::ScopedSaveState ss (g);
        g.reduceClipRegion (shape);
        juce::Path streak;
        streak.addQuadrilateral (r.getX() + 30.0f, r.getY(), r.getX() + 90.0f, r.getY(),
                                 r.getX() + 10.0f, r.getBottom(), r.getX() - 50.0f, r.getBottom());
        g.setColour (juce::Colours::white.withAlpha (0.035f));
        g.fillPath (streak);
    }
    g.setColour (accent.withAlpha (edgeAlpha));
    g.strokePath (shape, juce::PathStrokeType (1.2f));
    for (auto p : { r.getTopLeft(), r.getTopRight(), r.getBottomLeft(), r.getBottomRight() })
    {
        const float sx = p.x < r.getCentreX() ? 1.0f : -1.0f, sy = p.y < r.getCentreY() ? 1.0f : -1.0f;
        const juce::Point<float> c (p.x + sx * 14.0f, p.y + sy * 14.0f);
        g.setGradientFill (juce::ColourGradient (juce::Colour (0xffe3e6ea), c.x - 2.0f, c.y - 3.0f,
                                                 juce::Colour (0xff50545a), c.x + 4.0f, c.y + 4.0f, true));
        g.fillEllipse (c.x - 4.5f, c.y - 4.5f, 9.0f, 9.0f);
    }
}

static void title (juce::Graphics& g)
{
    const auto f = font (juce::Font::getDefaultSerifFontName(), 34.0f, juce::Font::italic);
    const float w1 = textWidth (f, "The Bow", 0.0f);
    tube (g, textPath (f, "The Bow", 46.0f, 44.0f), BowottoColours::violet, 1.4f);
    tube (g, textPath (f, "otto", 46.0f + w1 + 2.0f, 44.0f), BowottoColours::amber, 1.4f);
}

static void heading (juce::Graphics& g, const juce::String& t, juce::Point<float> c, juce::Colour accent)
{
    tube (g, textPathCentred (font (juce::Font::getDefaultSansSerifFontName(), 17.0f, juce::Font::plain), t, c, 2.6f),
          accent, 1.2f);
}

static void label (juce::Graphics& g, const juce::String& text, juce::Rectangle<float> r)
{
    g.setColour (juce::Colours::white.withAlpha (0.55f));
    Ed::drawTrackedCentred (g, text, knobLabelFont(), r, kKnobLabelTracking + 0.8f);
}

/** The knob: a black glass puck with a neon ring and a neon pointer, held by three clips. */
static void knob (juce::Graphics& g, juce::Point<float> c, float R, float u, float angle, juce::Colour accent)
{
    const float twoPi = juce::MathConstants<float>::twoPi;
    auto polar = [&] (float r, float a) { return juce::Point<float> (c.x + r * std::sin (a), c.y - r * std::cos (a)); };
    auto disc  = [&] (float r) { return juce::Rectangle<float> (r * 2.0f, r * 2.0f).withCentre (c); };

    g.setColour (juce::Colours::black.withAlpha (0.55f));
    g.fillEllipse (disc (R).translated (0.0f, 3.0f * u).expanded (1.5f));
    g.setGradientFill (juce::ColourGradient (juce::Colour (0xff1c1c20), c.x, c.y - R, juce::Colour (0xff050506), c.x, c.y + R, false));
    g.fillEllipse (disc (R));
    g.setColour (juce::Colours::black);
    g.drawEllipse (disc (R), 1.2f);

    juce::Path ring;
    ring.addEllipse (disc (R * 0.74f));
    tube (g, ring, accent, juce::jmax (1.0f, 1.1f * u));

    juce::Path ptr;
    ptr.startNewSubPath (polar (R * 0.12f, angle));
    ptr.lineTo (polar (R * 0.74f, angle));
    tube (g, ptr, accent, juce::jmax (1.0f, 1.3f * u));

    for (int i = 0; i < 3; ++i)
    {
        const auto p = polar (R * 0.74f, angle + 2.1f + (float) i * 2.1f);
        g.setColour (juce::Colour (0xff8a8e95));
        g.fillRect (p.x - 1.6f, p.y - 1.6f, 3.2f, 3.2f);
    }
    juce::ignoreUnused (twoPi);
}
} // namespace neon


//==============================================================================
BowottoLookAndFeel::BowottoLookAndFeel()
{
    setColour (juce::Slider::textBoxTextColourId,       text.withAlpha (0.85f));
    setColour (juce::Slider::textBoxOutlineColourId,    juce::Colours::transparentBlack);
    setColour (juce::Slider::textBoxBackgroundColourId, juce::Colours::transparentBlack);
    setColour (juce::Label::textColourId,               text);
    setColour (juce::ComboBox::textColourId,            text);
    setColour (juce::ComboBox::backgroundColourId,      juce::Colour (0xff141519));
    setColour (juce::ComboBox::outlineColourId,         violet.withAlpha (0.4f));
    setColour (juce::ComboBox::arrowColourId,           violet);
    setColour (juce::PopupMenu::backgroundColourId,     juce::Colour (0xff0c0d12));
    setColour (juce::PopupMenu::textColourId,           text);
    setColour (juce::PopupMenu::highlightedBackgroundColourId, violet.withAlpha (0.35f));
    setColour (juce::PopupMenu::highlightedTextColourId, juce::Colours::white);
}

//==============================================================================
// The family knob: layered glow arcs over a knurled steel dish, glowing
// arrow pointer. Straight from The Toa's drawRotarySlider, accent per knob.
void BowottoLookAndFeel::drawRotarySlider (juce::Graphics& g, int x, int y, int w, int h,
                                           float pos, float startAngle, float endAngle,
                                           juce::Slider& slider)
{
    // The family glow arc and a dotted scale that lights up to the setting,
    // then the Neon Dive puck (neon::knob) on top.
    const bool  isMorph = slider.getComponentID() == "morph";
    const auto  accent  = isMorph ? BowottoColours::morphBlend (pos)
                                  : slider.findColour (juce::Slider::rotarySliderFillColourId);

    const auto  bounds = juce::Rectangle<int> (x, y, w, h).toFloat();
    const auto  centre = bounds.getCentre();
    const float knobR  = juce::jmin (bounds.getWidth(), bounds.getHeight()) * 0.5f - 17.0f;
    const float arcR   = knobR + 7.0f;
    const float sweep  = endAngle - startAngle;
    const float angle  = startAngle + pos * sweep;

    if (knobR <= 4.0f)
        return;

    const float u = knobR / 31.0f;
    auto polar = [&] (float r, float a)
    {
        return juce::Point<float> (centre.x + r * std::sin (a), centre.y - r * std::cos (a));
    };
    auto arcPath = [&] (float a0, float a1)
    {
        juce::Path p;
        p.addCentredArc (centre.x, centre.y, arcR, arcR, 0.0f, a0, a1, true);
        return p;
    };
    const juce::PathStrokeType::EndCapStyle roundCap = juce::PathStrokeType::rounded;

    // --- scale dots on the chassis (ring coordinates: absolute px) -----------
    {
        constexpr int numDots = 11;
        for (int i = 0; i < numDots; ++i)
        {
            const float t   = (float) i / (float) (numDots - 1);
            const bool  lit = t <= pos + 0.004f;
            const float r   = (i % 5 == 0) ? 1.5f : 1.0f;
            const auto  p   = polar (arcR + 7.5f, startAngle + t * sweep);
            const auto  c   = isMorph ? BowottoColours::morphBlend (t) : accent;

            if (lit)
            {
                g.setColour (c.withAlpha (0.22f));
                g.fillEllipse (p.x - r - 1.6f, p.y - r - 1.6f, (r + 1.6f) * 2.0f, (r + 1.6f) * 2.0f);
            }
            g.setColour (lit ? c : juce::Colours::white.withAlpha (0.17f));
            g.fillEllipse (p.x - r, p.y - r, r * 2.0f, r * 2.0f);
        }
    }

    // --- the family glow arc --------------------------------------------------
    {
        const auto back = arcPath (startAngle, endAngle);
        g.setColour (juce::Colour (0xff0c0c0e));
        g.strokePath (back, juce::PathStrokeType (2.6f, juce::PathStrokeType::curved, roundCap));

        if (! isMorph)
        {
            g.setColour (accent.withAlpha (0.14f));
            g.strokePath (back, juce::PathStrokeType (4.0f, juce::PathStrokeType::curved, roundCap));

            if (pos > 0.004f)
            {
                const auto value = arcPath (startAngle, angle);
                const float widths[] = { 7.0f, 4.0f, 1.8f };
                const float alphas[] = { 0.18f, 0.45f, 1.0f };
                for (int k = 0; k < 3; ++k)
                {
                    g.setColour (accent.withAlpha (alphas[k]));
                    g.strokePath (value, juce::PathStrokeType (widths[k], juce::PathStrokeType::curved, roundCap));
                }
                g.setColour (accent.brighter (0.7f).withAlpha (0.7f));
                g.strokePath (value, juce::PathStrokeType (0.7f, juce::PathStrokeType::curved, roundCap));
            }
        }
        else
        {
            // MORPH's arc is the journey itself: ember amber at the guitar end,
            // through hot ember-rose, to violet at the strings end. Each
            // segment carries its own colour, so the arc never washes out at
            // the centre detent the way a straight RGB blend does.
            constexpr int segs = 72;
            const float da = sweep / (float) segs;
            for (int pass = 0; pass < 4; ++pass)
            {
                const float width = pass == 0 ? 4.0f : pass == 1 ? 8.0f : pass == 2 ? 4.4f : 2.0f;
                for (int s = 0; s < segs; ++s)
                {
                    const float t0 = (float) s / (float) segs;
                    const bool  on = t0 < pos - 0.0005f;
                    if (pass > 0 && ! on)
                        continue;
                    const float a0 = startAngle + (float) s * da;
                    const float a1 = juce::jmin (a0 + da + 0.012f,
                                                 pass == 0 ? endAngle : angle);
                    if (a1 <= a0)
                        continue;
                    const auto c = BowottoColours::morphBlend (t0 + 0.5f / (float) segs);
                    const float alpha = pass == 0 ? 0.16f : pass == 1 ? 0.18f : pass == 2 ? 0.45f : 1.0f;
                    g.setColour (c.withAlpha (alpha));
                    g.strokePath (arcPath (a0, a1),
                                  juce::PathStrokeType (width, juce::PathStrokeType::curved,
                                                        juce::PathStrokeType::butt));
                }
            }
        }
    }

    neon::knob (g, centre, knobR, u, angle, accent);
}

//==============================================================================
// Vulture-school stomp toggle: recessed steel pill, accent LED, engraved label.
void BowottoLookAndFeel::drawToggleButton (juce::Graphics& g, juce::ToggleButton& b,
                                           bool highlighted, bool)
{
    auto r = b.getLocalBounds().toFloat().reduced (1.5f);
    const bool on = b.getToggleState();
    const auto accent = b.isColourSpecified (kAccentColourId) ? b.findColour (kAccentColourId)
                       : b.getComponentID() == "violet"        ? violet
                                                                : amber;

    g.setColour (juce::Colours::black.withAlpha (0.55f));
    g.fillRoundedRectangle (r.translated (0.0f, 1.5f), 5.0f);

    g.setGradientFill (juce::ColourGradient (juce::Colour (0xff34363c), r.getX(), r.getY(),
                                             juce::Colour (0xff17181c), r.getX(), r.getBottom(), false));
    g.fillRoundedRectangle (r, 5.0f);
    g.setColour (on ? accent.withAlpha (0.8f) : juce::Colour (0xff0a0a0c));
    g.drawRoundedRectangle (r, 5.0f, 1.2f);

    if (on)
    {
        g.setColour (accent.withAlpha (0.12f));
        g.fillRoundedRectangle (r, 5.0f);
    }

    // LED.
    const auto led = juce::Rectangle<float> (7.0f, 7.0f)
                         .withCentre ({ r.getX() + 12.0f, r.getCentreY() });
    if (on)
    {
        g.setColour (accent.withAlpha (0.30f));
        g.fillEllipse (led.expanded (4.0f));
        g.setColour (accent);
    }
    else
        g.setColour (juce::Colour (0xff2a2b30));
    g.fillEllipse (led);

    g.setColour (on ? text : (highlighted ? text.withAlpha (0.8f) : dimText));
    g.setFont (juce::Font (juce::FontOptions (11.5f, juce::Font::bold)));
    g.drawText (b.getButtonText(), r.withTrimmedLeft (18.0f), juce::Justification::centred);
}

void BowottoLookAndFeel::drawComboBox (juce::Graphics& g, int width, int height,
                                       bool, int, int, int, int, juce::ComboBox&)
{
    const auto r = juce::Rectangle<float> (0.0f, 0.0f, (float) width, (float) height)
                       .reduced (1.0f);
    g.setGradientFill (juce::ColourGradient (glassTop, r.getX(), r.getY(),
                                             glassBottom, r.getX(), r.getBottom(), false));
    g.fillRoundedRectangle (r, 5.0f);
    g.setColour (violet.withAlpha (0.45f));
    g.drawRoundedRectangle (r, 5.0f, 1.1f);

    juce::Path arrowPath;
    const float ax = (float) width - 14.0f, ay = (float) height * 0.5f;
    arrowPath.addTriangle (ax - 4.0f, ay - 2.5f, ax + 4.0f, ay - 2.5f, ax, ay + 3.5f);
    g.setColour (violet);
    g.fillPath (arrowPath);
}

juce::Font BowottoLookAndFeel::getComboBoxFont (juce::ComboBox&)
{
    return juce::Font (juce::FontOptions (11.0f, juce::Font::bold));
}

//==============================================================================
// TabDisplay — the PEDALS takeover panel, 2x2: PHASER/CHORUS on top,
// ECHO/REVERB below. Opened from the PEDALS tab the main editor draws up
// top; this component only ever occupies the exact footprint MAIN's knobs
// use, so it replaces them instead of piling on top.
//==============================================================================
TabDisplay::TabDisplay (TheBowottoAudioProcessor& p) : processorRef (p)
{
    auto addPedalKnob = [this] (juce::Slider& s, const juce::String& paramId,
                                const juce::String& label, juce::Colour accent)
    {
        s.setSliderStyle (juce::Slider::RotaryHorizontalVerticalDrag);
        s.setTextBoxStyle (juce::Slider::NoTextBox, false, 0, 0);
        s.setColour (juce::Slider::rotarySliderFillColourId, accent);
        s.setPopupDisplayEnabled (false, true, this);
        addAndMakeVisible (s);
        sliderAttachments.push_back (std::make_unique<SliderAttachment> (processorRef.apvts, paramId, s));
        knobLabels.push_back ({ &s, label });
    };

    addPedalKnob (phaserRate,  "phaserrate",  "RATE",  phaserYellow);
    addPedalKnob (phaserDepth, "phaserdepth", "DEPTH", phaserYellow);
    addPedalKnob (phaserMix,   "phasermix",   "MIX",   phaserYellow);
    addPedalKnob (chorusRate,  "chorusrate",  "RATE",  chorusBlue);
    addPedalKnob (chorusDepth, "chorusdepth", "DEPTH", chorusBlue);
    addPedalKnob (chorusMix,   "chorusmix",   "MIX",   chorusBlue);
    addPedalKnob (echoTime,    "echotime",    "TIME",  echoGreen);
    addPedalKnob (echoFb,      "echofb",      "FEED",  echoGreen);
    addPedalKnob (echoMix,     "echomix",     "MIX",   echoGreen);
    addPedalKnob (reverbSize,  "reverbsize",  "SIZE",  reverbRed);
    addPedalKnob (reverbMix,   "reverbmix",   "MIX",   reverbRed);

    phaserOn.setColour (BowottoLookAndFeel::kAccentColourId, phaserYellow);
    chorusOn.setColour (BowottoLookAndFeel::kAccentColourId, chorusBlue);
    echoOn.setColour   (BowottoLookAndFeel::kAccentColourId, echoGreen);
    reverbOn.setColour (BowottoLookAndFeel::kAccentColourId, reverbRed);
    for (auto* t : { &phaserOn, &chorusOn, &echoOn, &reverbOn })
        addAndMakeVisible (*t);

    buttonAttachments.push_back (std::make_unique<ButtonAttachment> (processorRef.apvts, "phaseron", phaserOn));
    buttonAttachments.push_back (std::make_unique<ButtonAttachment> (processorRef.apvts, "choruson", chorusOn));
    buttonAttachments.push_back (std::make_unique<ButtonAttachment> (processorRef.apvts, "echoon",   echoOn));
    buttonAttachments.push_back (std::make_unique<ButtonAttachment> (processorRef.apvts, "reverbon", reverbOn));

    // SYNC: a small toggle that swaps the RATE/TIME knob for a tempo-locked
    // note-division picker. REVERB has no rate concept, so it gets neither.
    phaserSyncBtn.setColour (BowottoLookAndFeel::kAccentColourId, phaserYellow);
    chorusSyncBtn.setColour (BowottoLookAndFeel::kAccentColourId, chorusBlue);
    echoSyncBtn.setColour   (BowottoLookAndFeel::kAccentColourId, echoGreen);
    for (auto* t : { &phaserSyncBtn, &chorusSyncBtn, &echoSyncBtn })
        addAndMakeVisible (*t);

    buttonAttachments.push_back (std::make_unique<ButtonAttachment> (processorRef.apvts, "phasersync", phaserSyncBtn));
    buttonAttachments.push_back (std::make_unique<ButtonAttachment> (processorRef.apvts, "chorussync", chorusSyncBtn));
    buttonAttachments.push_back (std::make_unique<ButtonAttachment> (processorRef.apvts, "echosync",   echoSyncBtn));

    auto setupDivisionBox = [this] (juce::ComboBox& box, const juce::String& paramId)
    {
        if (auto* choiceParam = dynamic_cast<juce::AudioParameterChoice*> (processorRef.apvts.getParameter (paramId)))
            box.addItemList (choiceParam->choices, 1);
        addAndMakeVisible (box);
        comboAttachments.push_back (std::make_unique<ComboAttachment> (processorRef.apvts, paramId, box));
    };
    setupDivisionBox (phaserDivisionBox, "phaserdivision");
    setupDivisionBox (chorusDivisionBox, "chorusdivision");
    setupDivisionBox (echoDivisionBox,   "echodivision");

    updateSyncVisibility();
    startTimerHz (15);
}

TabDisplay::~TabDisplay() = default;

void TabDisplay::updateSyncVisibility()
{
    const bool phaserSynced = processorRef.apvts.getRawParameterValue ("phasersync")->load() > 0.5f;
    phaserRate.setVisible (! phaserSynced);
    phaserDivisionBox.setVisible (phaserSynced);

    const bool chorusSynced = processorRef.apvts.getRawParameterValue ("chorussync")->load() > 0.5f;
    chorusRate.setVisible (! chorusSynced);
    chorusDivisionBox.setVisible (chorusSynced);

    const bool echoSynced = processorRef.apvts.getRawParameterValue ("echosync")->load() > 0.5f;
    echoTime.setVisible (! echoSynced);
    echoDivisionBox.setVisible (echoSynced);
}

void TabDisplay::timerCallback()
{
    updateSyncVisibility();
    repaint();
}

void TabDisplay::resized()
{
    const auto content = getLocalBounds().toFloat().reduced (14.0f, 12.0f);

    // 2x2: PHASER/CHORUS on top, ECHO/REVERB below. Each cell gets a full
    // half-width, half-height footprint — reverb only has SIZE+MIX (2
    // knobs), the rest have three.
    const float colW = content.getWidth() * 0.5f;
    const float rowH = content.getHeight() * 0.5f;
    const float knobSize = 74.0f;

    juce::ToggleButton* toggles[kNumPedals] = { &phaserOn, &chorusOn, &echoOn, &reverbOn };
    juce::Slider* knobs[kNumPedals][3] = {
        { &phaserRate, &phaserDepth, &phaserMix },
        { &chorusRate, &chorusDepth, &chorusMix },
        { &echoTime,   &echoFb,      &echoMix   },
        { &reverbSize, &reverbMix,   nullptr    }
    };

    for (int pedal = 0; pedal < kNumPedals; ++pedal)
    {
        const int   col = pedal % 2;
        const int   row = pedal / 2;
        const float cx  = content.getX() + (float) col * colW;
        const float cy  = content.getY() + (float) row * rowH;

        const auto body = juce::Rectangle<float> (cx + 10.0f, cy + 8.0f, colW - 20.0f, rowH - 16.0f);
        pedalBounds[(size_t) pedal] = body;

        toggles[pedal]->setBounds ((int) (body.getCentreX() - 50.0f), (int) body.getY() + 10, 100, 30);

        const int   numKnobs   = knobs[pedal][2] != nullptr ? 3 : 2;
        const float rowY       = body.getY() + 62.0f;
        const float totalKnobW = (float) numKnobs * knobSize;
        const float startX     = body.getCentreX() - totalKnobW * 0.5f;

        for (int k = 0; k < numKnobs; ++k)
            knobs[pedal][k]->setBounds ((int) (startX + (float) k * knobSize), (int) rowY,
                                        (int) knobSize, (int) knobSize);
    }

    // SYNC toggle + DIVISION combo overlay the first knob's slot (RATE for
    // phaser/chorus, TIME for echo) — REVERB has no rate concept.
    auto layoutSync = [] (juce::ToggleButton& syncBtn, juce::ComboBox& divBox, juce::Slider& firstKnob)
    {
        const auto kb = firstKnob.getBounds();
        syncBtn.setBounds (kb.getX() + 6, kb.getY() - 16, kb.getWidth() - 12, 12);
        // Just wide enough for "1/16T"/"1/16D" (the longest labels) + arrow.
        divBox.setBounds (kb.getCentreX() - 32, kb.getY() + kb.getHeight() / 2 - 12, 64, 22);
    };

    layoutSync (phaserSyncBtn, phaserDivisionBox, phaserRate);
    layoutSync (chorusSyncBtn, chorusDivisionBox, chorusRate);
    layoutSync (echoSyncBtn,   echoDivisionBox,   echoTime);
}

void TabDisplay::paint (juce::Graphics& g)
{
    const auto bounds = getLocalBounds().toFloat();

    // The takeover slab: one big black-glass backboard over the wall.
    neon::glassPanel (g, bounds, juce::Colours::white, 0.12f);

    const juce::ToggleButton* toggles[kNumPedals] = { &phaserOn, &chorusOn, &echoOn, &reverbOn };
    const juce::Colour pedalAccents[kNumPedals] = { phaserYellow, chorusBlue, echoGreen, reverbRed };

    for (int pedal = 0; pedal < kNumPedals; ++pedal)
    {
        const auto body   = pedalBounds[(size_t) pedal];
        const bool on     = toggles[pedal]->getToggleState();
        const auto accent = pedalAccents[pedal];

        // Each pedal is outlined in its own neon tube: lit when it's on,
        // dead glass when it's off — the on/off state reads from across a room.
        g.setColour (juce::Colours::black.withAlpha (0.55f));
        g.fillRoundedRectangle (body, 8.0f);
        juce::Path outline;
        outline.addRoundedRectangle (body.reduced (2.0f), 7.0f);
        if (on)
            neon::tube (g, outline, accent, 1.0f);
        else
            neon::tubeOff (g, outline, accent, 1.0f);
    }

    // Knob labels (RATE / DEPTH / MIX / TIME / FEED / SIZE) — skip whichever
    // slot SYNC has swapped for a division combo box.
    for (auto& [comp, label] : knobLabels)
    {
        if (! comp->isVisible())
            continue;
        const auto b = comp->getBounds();
        neon::label (g, label, juce::Rectangle<float> ((float) b.getX() - 10.0f, (float) b.getBottom() - 2.0f,
                                                       (float) b.getWidth() + 20.0f, 14.0f));
    }

    // Glass sheen across the top of the well.
    g.setGradientFill (juce::ColourGradient (juce::Colours::white.withAlpha (0.05f),
                                             bounds.getX(), bounds.getY(),
                                             juce::Colours::transparentBlack,
                                             bounds.getX(), bounds.getY() + 30.0f, false));
    g.fillRoundedRectangle (bounds.withHeight (30.0f), 10.0f);
}

//==============================================================================
TheBowottoAudioProcessorEditor::TheBowottoAudioProcessorEditor (TheBowottoAudioProcessor& p)
    : AudioProcessorEditor (p), proc (p)
{
    setLookAndFeel (&lookAndFeel);

    // Amber = the Muff half, violet = the Bow half. MORPH starts amber and
    // crossfades its glow to violet in timerCallback as the knob turns.
    addKnob (sustain,  "sustain", "SUSTAIN", amber);
    addKnob (tone,     "tone",    "TONE",    amber);
    addKnob (scoop,    "scoop",   "SCOOP",   amber);
    addKnob (gain,     "gain",    "GAIN",    amber);
    addKnob (morph,    "morph",   "MORPH",   amber);
    morph.setComponentID ("morph");   // the hero knob gets a different pointer, see drawRotarySlider
    addKnob (gateKnob, "gate",    "GATE",    steel);
    addKnob (swell,    "swell",   "SWELL",   violet);
    addKnob (force,    "force",   "BOW",     violet);
    addKnob (vibrato,  "vibrato", "VIBRATO", violet);
    addKnob (rosin,    "rosin",   "ROSIN",   violet);
    addKnob (section,  "section", "SECTION", violet);
    addKnob (output,   "output",  "OUTPUT",  steel);

    addAndMakeVisible (muffOn);
    buttonAttachments.push_back (std::make_unique<ButtonAttachment> (proc.apvts, "muffon", muffOn));

    body.addItemList ({ "VIOLIN", "VIOLA", "CELLO" }, 1);
    addAndMakeVisible (body);
    bodyAttachment = std::make_unique<ComboAttachment> (proc.apvts, "body", body);

    addChildComponent (tabDisplay);   // shown by setCurrentView()

    setSize (980, 520);
    brushed = neon::renderWall (980, 520);   // reuses the texture slot for the brick wall

    // Seed the morph readout from the PARAMETER, not the audio-thread tap —
    // the tap is only fresh once audio runs, and the editor can open first.
    shownMorph = proc.apvts.getRawParameterValue ("morph")->load() * 0.01f;
    morph.setColour (juce::Slider::rotarySliderFillColourId,
                     BowottoColours::morphBlend (shownMorph));

    updateViewVisibility();
    startTimerHz (30);
}

TheBowottoAudioProcessorEditor::~TheBowottoAudioProcessorEditor()
{
    setLookAndFeel (nullptr);
}

void TheBowottoAudioProcessorEditor::addKnob (juce::Slider& s, const juce::String& paramId,
                                              const juce::String& label, juce::Colour accent)
{
    s.setSliderStyle (juce::Slider::RotaryHorizontalVerticalDrag);
    s.setTextBoxStyle (juce::Slider::NoTextBox, false, 0, 0);
    s.setColour (juce::Slider::rotarySliderFillColourId, accent);
    s.setPopupDisplayEnabled (false, true, this);
    addAndMakeVisible (s);
    sliderAttachments.push_back (std::make_unique<SliderAttachment> (proc.apvts, paramId, s));
    knobLabels.push_back ({ &s, label });
}

void TheBowottoAudioProcessorEditor::timerCallback()
{
    const float m = proc.uiMorph.load (std::memory_order_relaxed);
    bool needsRepaint = false;
    if (std::abs (m - shownMorph) > 0.004f)
    {
        shownMorph = m;
        // The centre knob's glow crossfades fuzz-amber into string-violet.
        morph.setColour (juce::Slider::rotarySliderFillColourId,
                         morphBlend (m));
        needsRepaint = true;
    }

    // TUNER ribbon (MAIN view only, but poll regardless — cheap atomics).
    const int   note  = proc.uiTunerNote.load (std::memory_order_relaxed);
    const float hz    = proc.uiTunerHz.load (std::memory_order_relaxed);
    const float cents = proc.uiTunerCents.load (std::memory_order_relaxed);
    if (note != tunerMidiNote || std::abs (hz - tunerHz) > 0.05f || std::abs (cents - tunerCents) > 0.05f)
    {
        tunerMidiNote = note;
        tunerHz = hz;
        tunerCents = cents;
        needsRepaint = true;
    }

    if (needsRepaint && currentView == 0)
        repaint();
}

//==============================================================================
void TheBowottoAudioProcessorEditor::setCurrentView (int viewIndex)
{
    currentView = juce::jlimit (0, kNumViews - 1, viewIndex);
    updateViewVisibility();
    repaint();
}

void TheBowottoAudioProcessorEditor::updateViewVisibility()
{
    const bool mainView = currentView == 0;

    muffOn.setVisible (mainView);
    sustain.setVisible (mainView);
    tone.setVisible (mainView);
    scoop.setVisible (mainView);
    gain.setVisible (mainView);
    morph.setVisible (mainView);
    swell.setVisible (mainView);
    vibrato.setVisible (mainView);
    rosin.setVisible (mainView);
    section.setVisible (mainView);
    force.setVisible (mainView);
    body.setVisible (mainView);

    // GATE and OUTPUT are utility controls — always visible regardless of
    // view, same principle as THE TOA keeping its utility knobs outside the
    // pedal takeover's footprint.
    gateKnob.setVisible (true);
    output.setVisible (true);

    tabDisplay.setVisible (! mainView);
}

void TheBowottoAudioProcessorEditor::mouseDown (const juce::MouseEvent& e)
{
    for (int i = 0; i < kNumViews; ++i)
    {
        if (viewTabBounds[(size_t) i].contains (e.position.toFloat()))
        {
            setCurrentView (i);
            return;
        }
    }
}

//==============================================================================
// Family letterspacing. Verbatim from THE TOA (PluginEditor.cpp:2319-2344) and
// THE VULTURE (:1160-1180) — the house type rule is tracked uppercase, and
// JUCE's drawText has no letter-spacing, so tracked strings are drawn glyph by
// glyph. Tracking values in use across the family: 1.5 (brand), 12.5
// (PRODUCTIONS), 2.0-3.0 (product name), 2.6 (the 12 pt engine caption).
float TheBowottoAudioProcessorEditor::trackedWidth (const juce::String& text,
                                                    const juce::Font& font, float tracking)
{
    float total = 0.0f;

    for (auto character : text)
        total += juce::GlyphArrangement::getStringWidth (font, juce::String::charToString (character))
               + tracking;

    return juce::jmax (0.0f, total - tracking);
}

void TheBowottoAudioProcessorEditor::drawTracked (juce::Graphics& g, const juce::String& text,
                                                  const juce::Font& font, float x, float baselineY,
                                                  float tracking)
{
    g.setFont (font);
    float cursor = x;

    for (auto character : text)
    {
        const auto glyph = juce::String::charToString (character);
        g.drawSingleLineText (glyph, juce::roundToInt (cursor), juce::roundToInt (baselineY));
        cursor += juce::GlyphArrangement::getStringWidth (font, glyph) + tracking;
    }
}

void TheBowottoAudioProcessorEditor::drawTrackedCentred (juce::Graphics& g, const juce::String& text,
                                                         const juce::Font& font,
                                                         juce::Rectangle<float> area, float tracking)
{
    const float x = area.getCentreX() - trackedWidth (text, font, tracking) * 0.5f;
    // Same vertical centring JUCE's drawText uses: centre the ascent/descent
    // box in the rect, then draw from the baseline.
    const float baseline = area.getCentreY() + (font.getAscent() - font.getDescent()) * 0.5f;

    drawTracked (g, text, font, x, baseline, tracking);
}

//==============================================================================
juce::Image TheBowottoAudioProcessorEditor::renderBrushedTexture (int width, int height)
{
    juce::Image img (juce::Image::ARGB, juce::jmax (1, width), juce::jmax (1, height), true);

    juce::Graphics g (img);
    juce::Random rnd (0xb0b0770);

    const int strokes = width * height / 34;
    for (int i = 0; i < strokes; ++i)
    {
        const float x   = rnd.nextFloat() * (float) width;
        const float y   = rnd.nextFloat() * (float) height;
        const float len = 5.0f + rnd.nextFloat() * 28.0f;

        g.setColour ((rnd.nextBool() ? juce::Colours::white : juce::Colours::black)
                         .withAlpha (0.016f + rnd.nextFloat() * 0.022f));
        g.drawLine (x, y, x + len, y, 1.0f);
    }
    return img;
}

void TheBowottoAudioProcessorEditor::drawScrew (juce::Graphics& g, juce::Point<float> centre,
                                                float angleDegrees)
{
    // Verbatim from THE TOA (PluginEditor.cpp:2400-2423). What Bowotto had
    // drifted on, value by value: shadow alpha 0.5 -> 0.85 and offset 1.5 -> 1.0
    // (a tighter, darker contact shadow); gradient end 0xff2a2b30 -> 0xff1b1c20
    // and its focus (cx + r, cy + r) -> (cx, cy + r), so the fall-off runs
    // straight down instead of diagonally; the missing 0.55 -> 0xff3a3c42 mid
    // stop, which is what gives the head its machined shoulder; no outline ring
    // (Bowotto drew 0xff0c0c0e at 1 px, which flattened the head into a disc);
    // slot 1.8 px / 0xff101114 -> 1.6 px / 0xff111214.
    const float r    = 6.5f;
    const auto  rect = juce::Rectangle<float> (r * 2.0f, r * 2.0f).withCentre (centre);

    g.setColour (juce::Colours::black.withAlpha (0.85f));
    g.fillEllipse (rect.translated (0.0f, 1.0f));

    juce::ColourGradient grad (juce::Colour (0xff6a6d74), centre.x - r * 0.35f, centre.y - r * 0.4f,
                               juce::Colour (0xff1b1c20), centre.x, centre.y + r, true);
    grad.addColour (0.55, juce::Colour (0xff3a3c42));
    g.setGradientFill (grad);
    g.fillEllipse (rect);

    const float a  = juce::degreesToRadians (angleDegrees);
    const float dx = std::cos (a) * (r - 2.0f);
    const float dy = std::sin (a) * (r - 2.0f);

    g.setColour (juce::Colour (0xff111214));
    g.drawLine (centre.x - dx, centre.y - dy, centre.x + dx, centre.y + dy, 1.6f);
}

//==============================================================================
// The family's three-layer recess, from THE TOA (PluginEditor.cpp:2744-2752):
// an outer steel lip, a near-black well, then a 1 px highlight on the well's
// edge. It is what makes a display look sunk into the panel instead of printed
// on it. The Toa's inner element is radius 4 and its two bezel layers are
// radius 6 and 7 — i.e. inner+2 at expanded(3) and inner+3 at expanded(5) — so
// the radii here follow Bowotto's own radius 8 glass rather than copying 6/7,
// which on an r8 element would push the bezel's corners inside the thing it
// frames.
void TheBowottoAudioProcessorEditor::drawRecessBezel (juce::Graphics& g,
                                                      juce::Rectangle<float> inner,
                                                      float innerRadius)
{
    g.setColour (juce::Colour (0xff2a2a30));
    g.fillRoundedRectangle (inner.expanded (5.0f), innerRadius + 3.0f);
    g.setColour (displayBg);
    g.fillRoundedRectangle (inner.expanded (3.0f), innerRadius + 2.0f);
    g.setColour (juce::Colour (0xff34343a));
    g.drawRoundedRectangle (inner.expanded (3.0f), innerRadius + 2.0f, 1.0f);
}

//==============================================================================
void TheBowottoAudioProcessorEditor::paintTunerRibbon (juce::Graphics& g, juce::Rectangle<float> area)
{
    // Wide and thin — a single-row chromatic readout, not a big takeover
    // display. Sits at the bottom of the MAIN page, always visible there.
    static const char* noteNames[] = { "C", "C#", "D", "D#", "E", "F",
                                       "F#", "G", "G#", "A", "A#", "B" };

    const bool haveNote = tunerMidiNote >= 0;
    const bool inTune   = haveNote && std::abs (tunerCents) <= 5.0f;
    const auto green    = juce::Colour (0xff3ddc6a);

    // Glass strip background, in the family's recessed housing.
    drawRecessBezel (g, area, 8.0f);
    g.setColour (juce::Colours::black.withAlpha (0.5f));
    g.fillRoundedRectangle (area.translated (0.0f, 2.0f), 8.0f);
    g.setGradientFill (juce::ColourGradient (glassTop, area.getX(), area.getY(),
                                             glassBottom, area.getX(), area.getBottom(), false));
    g.fillRoundedRectangle (area, 8.0f);
    g.setColour ((inTune ? green : dimText).withAlpha (0.4f));
    g.drawRoundedRectangle (area, 8.0f, 1.1f);

    // The cents scale fills the whole strip evenly, symmetric margins both
    // sides — no reserved note column sitting empty when nothing's playing.
    const float scaleL = area.getX() + 16.0f;
    const float scaleR = area.getRight() - 16.0f;
    const float scaleW = scaleR - scaleL;
    const float scaleY = area.getCentreY();

    // Note name + octave + Hz float over the left end of the scale only
    // when a note is actually detected.
    if (haveNote)
    {
        const auto name = juce::String (noteNames[tunerMidiNote % 12]);
        const auto oct  = juce::String (tunerMidiNote / 12 - 1);
        auto noteArea = area.withWidth (100.0f).reduced (10.0f, 5.0f);

        g.setFont (juce::Font (juce::FontOptions (20.0f, juce::Font::bold)));
        g.setColour (inTune ? green : text);
        g.drawText (name + oct, noteArea.withTrimmedBottom (12.0f), juce::Justification::centredLeft);

        g.setFont (juce::Font (juce::FontOptions (9.0f, juce::Font::bold)));
        g.setColour (dimText);
        g.drawText (juce::String (tunerHz, 1) + " Hz",
                    noteArea.withTrimmedTop (noteArea.getHeight() - 12.0f), juce::Justification::centredLeft);
    }

    g.setColour (juce::Colours::white.withAlpha (0.12f));
    g.drawLine (scaleL, scaleY, scaleR, scaleY, 1.0f);

    for (int c = -50; c <= 50; c += 10)
    {
        const float x = scaleL + scaleW * (float) (c + 50) / 100.0f;
        const bool major = c == 0 || std::abs (c) == 50;
        g.setColour (juce::Colours::white.withAlpha (major ? 0.4f : 0.15f));
        g.drawLine (x, scaleY - (major ? 6.0f : 3.5f), x, scaleY + (major ? 6.0f : 3.5f),
                    major ? 1.3f : 0.7f);
    }

    {
        const float zl = scaleL + scaleW * 45.0f / 100.0f;
        const float zr = scaleL + scaleW * 55.0f / 100.0f;
        g.setColour ((inTune ? green : juce::Colours::white).withAlpha (inTune ? 0.25f : 0.06f));
        g.fillRoundedRectangle (juce::Rectangle<float> (zl, scaleY - 6.0f, zr - zl, 12.0f), 3.0f);
    }

    if (haveNote)
    {
        const float clamped = juce::jlimit (-50.0f, 50.0f, tunerCents);
        const float nx = scaleL + scaleW * (clamped + 50.0f) / 100.0f;
        const auto needleCol = inTune ? green : violet;

        g.setColour (needleCol.withAlpha (0.35f));
        g.drawLine (nx, scaleY - 9.0f, nx, scaleY + 9.0f, 4.5f);
        g.setColour (needleCol);
        g.drawLine (nx, scaleY - 9.0f, nx, scaleY + 9.0f, 1.6f);

        g.setFont (juce::Font (juce::FontOptions (9.0f, juce::Font::bold)));
        g.setColour (dimText);
        g.drawText ((tunerCents >= 0 ? "+" : "") + juce::String (tunerCents, 1) + " ct",
                    juce::Rectangle<float> (scaleR - 42.0f, area.getY() + 3.0f, 42.0f, 11.0f),
                    juce::Justification::centredRight);
    }
}

//==============================================================================
void TheBowottoAudioProcessorEditor::paint (juce::Graphics& g)
{
    const float w = (float) getWidth(), h = (float) getHeight();

    // --- the wall: brick, rendered once in the constructor ----------------
    g.drawImageAt (brushed, 0, 0);
    neon::wallGlow (g, w, h);

    // --- corner screws -------------------------------------------------------
    // 21, not 20 — the family's inset (the-toa:2766-2769, the-vulture).
    drawScrew (g, { 21.0f,     21.0f },      35.0f);
    drawScrew (g, { w - 21.0f, 21.0f },      70.0f);
    drawScrew (g, { 21.0f,     h - 21.0f }, 110.0f);
    drawScrew (g, { w - 21.0f, h - 21.0f },  20.0f);

    // --- branding ------------------------------------------------------------
    // Neon script: violet "The Bow", amber "otto" — the plugin's two halves.
    neon::title (g);

    // Caption line — same role as the Toa/Vulture "| GUITAR AMPLIFICATION
    // ENGINE" sub-line, so the same tracking (2.6) and the same drawTracked
    // path rather than a plain drawText.
    {
        const juce::Font captionFont { juce::FontOptions (11.0f, juce::Font::plain) };
        g.setColour (dimText);
        drawTracked (g, "CORE FOCUS PRODUCTIONS   |   FUZZ INTO STRINGS", captionFont,
                     44.0f, 52.0f + captionFont.getAscent(), 2.6f);
    }

    // Header rule: amber fading into violet, left to right.
    juce::ColourGradient rule (amber, 42.0f, 0.0f, violet, w - 42.0f, 0.0f, false);
    g.setGradientFill (rule);
    g.fillRect (juce::Rectangle<float> (42.0f, 72.0f, w - 84.0f, 1.6f));


    // --- the two top view tabs: MAIN / PEDALS --------------------------------
    {
        static const char* viewNames[] = { "MAIN", "PEDALS" };

        // Dark ground with a lit accent, both tabs, lit state carried by the
        // outline and the text — not by inverting the fill. The old active tab
        // was a gold SLAB with black text (modal #ae8d51, rel-lum 0.286,
        // 6.07:1 on the chassis), i.e. 2.2x the luminance of the Toa's active
        // tab (#1b5cda, 0.129) and brighter than the hero MORPH knob. One
        // accent for both tabs, and it is violet: the catalogue of record
        // (corefocus-plugins-page/index.html) declares Bowotto as #7B5CFF.
        // Gold is the star-engraving colour, not an accent.
        const juce::Font tabFont { juce::FontOptions (12.0f, juce::Font::bold) };

        for (int i = 0; i < kNumViews; ++i)
        {
            const auto r = viewTabBounds[(size_t) i];
            const bool active = i == currentView;

            g.setColour (displayBg);
            g.fillRoundedRectangle (r, 4.0f);
            g.setColour (violet.withAlpha (active ? 0.95f : 0.30f));
            g.drawRoundedRectangle (r.reduced (active ? 0.0f : 0.5f), 4.0f, active ? 1.3f : 1.0f);

            if (active)
            {
                // A lit tab reads as lit from a faint wash inside the frame,
                // the same way the stomp toggles do (drawToggleButton:141).
                g.setColour (violet.withAlpha (0.12f));
                g.fillRoundedRectangle (r, 4.0f);
            }

            // The inactive label has to step DOWN in luminance, not just in
            // hue: violet #b069ff is rel-lum 0.266 and dimText #8e8e97 is
            // 0.258, so accent-vs-dimText alone left the two tabs 14% apart in
            // mean luminance and neither read as the selected one. At 0.65 the
            // inactive label blends to #67656c (rel-lum 0.139) — a 1.9x step,
            // and still 4.0:1 on displayBg at 12 pt bold.
            g.setColour (active ? violet : dimText.withAlpha (0.65f));
            drawTrackedCentred (g, viewNames[i], tabFont, r, 1.6f);
        }
    }

    // --- recessed panels: structure for the face ------------------------------
    auto panel = [&] (juce::Rectangle<float> r, juce::Colour c)
    {
        g.setColour (juce::Colours::black.withAlpha (0.30f));
        g.fillRoundedRectangle (r, 10.0f);
        g.setGradientFill (juce::ColourGradient (juce::Colours::black.withAlpha (0.38f), r.getX(), r.getY(),
                                                 juce::Colours::transparentBlack, r.getX(), r.getY() + 16.0f, false));
        g.fillRoundedRectangle (r, 10.0f);
        g.setColour (juce::Colours::white.withAlpha (0.055f));
        g.drawRoundedRectangle (r.translated (0.0f, 1.0f), 10.0f, 1.0f);
        g.setColour (juce::Colours::black.withAlpha (0.65f));
        g.drawRoundedRectangle (r, 10.0f, 1.2f);

        juce::ColourGradient hr (c.withAlpha (0.0f), r.getX() + 14.0f, 0.0f,
                                 c.withAlpha (0.0f), r.getRight() - 14.0f, 0.0f, false);
        hr.addColour (0.5, c.withAlpha (0.60f));
        g.setGradientFill (hr);
        g.fillRect (juce::Rectangle<float> (r.getX() + 14.0f, r.getY() + 0.5f, r.getWidth() - 28.0f, 1.2f));
    };

    // IN and OUT rails, either side of everything: the signal enters past the
    // gate on the left and leaves through the output on the right.
    panel ({ 28.0f, 104.0f, 68.0f, 336.0f }, steel);
    panel ({ w - 96.0f, 104.0f, 68.0f, 336.0f }, steel);
    {
        const juce::Font railFont { juce::FontOptions (10.0f, juce::Font::bold) };
        g.setColour (dimText.withAlpha (0.8f));
        drawTrackedCentred (g, "IN",  railFont, { 28.0f, 114.0f, 68.0f, 12.0f }, 2.4f);
        drawTrackedCentred (g, "OUT", railFont, { w - 96.0f, 114.0f, 68.0f, 12.0f }, 2.4f);
    }

    // --- MAIN view: section headings + glass morph display + tuner ribbon ----
    if (currentView == 0)
    {
        neon::glassPanel (g, { 106.0f, 104.0f, 268.0f, 336.0f }, amber);
        neon::glassPanel (g, { 606.0f, 104.0f, 268.0f, 336.0f }, violet);
        auto heading = [&] (const juce::String& t, float cx, float yy, juce::Colour c)
        {
            neon::heading (g, t, { cx, yy + 9.0f }, c);
        };

        heading ("THE MUFF", 240.0f, 114.0f, amber);
        heading ("THE BOW",  740.0f, 114.0f, violet);

        // --- the glass display behind the morph emblem -----------------------
        // y was 100, which put the glass's top edge 4 px INSIDE the tab row
        // (tabs 80..104): measured on the 15 Oct render, the MAIN tab's gold
        // ended at y99 and the glass took over at y100, so both tabs were being
        // cropped from 24 px to 20 px. The recess bezel expands 5 px further
        // and would have cropped 9 px. 111 clears the tabs by 2 px; the next
        // element below is the MORPH arc at y196, so the 11 px costs nothing.
        const juce::Rectangle<float> glass (386.0f, 111.0f, 208.0f, 62.0f);
        drawRecessBezel (g, glass, 8.0f);
        g.setColour (juce::Colours::black.withAlpha (0.5f));
        g.fillRoundedRectangle (glass.translated (0.0f, 2.0f), 8.0f);
        g.setGradientFill (juce::ColourGradient (glassTop, glass.getX(), glass.getY(),
                                                 glassBottom, glass.getX(), glass.getBottom(), false));
        g.fillRoundedRectangle (glass, 8.0f);
        g.setColour (morphBlend (shownMorph).withAlpha (0.5f));
        g.drawRoundedRectangle (glass, 8.0f, 1.2f);
        g.setGradientFill (juce::ColourGradient (juce::Colours::white.withAlpha (0.06f),
                                                 glass.getX(), glass.getY(),
                                                 juce::Colours::transparentBlack,
                                                 glass.getX(), glass.getCentreY(), false));
        g.fillRoundedRectangle (glass.withTrimmedBottom (glass.getHeight() * 0.5f), 8.0f);

        drawMorphEmblem (g, glass.reduced (10.0f, 4.0f), shownMorph);

        // --- knob labels (MAIN view only) -------------------------------------
        for (auto& [comp, label] : knobLabels)
        {
            const auto b = comp->getBounds();
            neon::label (g, label, juce::Rectangle<float> ((float) b.getX() - 10.0f, (float) b.getY() - 18.0f,
                                                           (float) b.getWidth() + 20.0f, 14.0f));
        }

        // What the two ends of MORPH's travel ARE, in their own colours.
        {
            const juce::Font endFont { juce::FontOptions (10.0f, juce::Font::bold) };
            const auto mb = morph.getBounds().toFloat();
            g.setColour (amber.withAlpha (0.85f));
            drawTrackedCentred (g, "FUZZ", endFont,
                                { mb.getX() - 22.0f, mb.getBottom() + 4.0f, 80.0f, 12.0f }, 2.4f);
            g.setColour (violet.withAlpha (0.9f));
            drawTrackedCentred (g, "STRINGS", endFont,
                                { mb.getRight() - 58.0f, mb.getBottom() + 4.0f, 80.0f, 12.0f }, 2.4f);
        }

        // --- tuner ribbon: wide and thin, bottom of the MAIN page -------------
        paintTunerRibbon (g, tunerRibbonBounds);
    }

    // GATE / OUTPUT utility labels — always visible. Same label spec as every
    // other knob on the face.
    g.setColour (dimText);
    for (auto* knob : { &gateKnob, &output })
    {
        const auto  b    = knob->getBounds();
        const auto* name = knob == &gateKnob ? "GATE" : "OUTPUT";
        neon::label (g, name, juce::Rectangle<float> ((float) b.getX() - 10.0f, (float) b.getY() - 18.0f,
                                                      (float) b.getWidth() + 20.0f, 14.0f));
    }

    // Gate LED.
    const float gateDb = proc.uiGateDb.load (std::memory_order_relaxed);
    const bool  gateOpen = gateDb > -1.0f;
    const auto  led = juce::Rectangle<float> (7.0f, 7.0f)
                          .withCentre ({ (float) gateKnob.getBounds().getCentreX(),
                                         (float) gateKnob.getY() - 34.0f });
    if (gateOpen)
    {
        g.setColour (amber.withAlpha (0.3f));
        g.fillEllipse (led.expanded (4.0f));
        g.setColour (amber);
    }
    else
        g.setColour (juce::Colour (0xff2a2b30));
    g.fillEllipse (led);

    // --- footer --------------------------------------------------------------
    // Was a flat 0xff121215 band across the full width. Measured, that band was
    // LIGHTER than the chassis directly above it (#121215 against #0f0c12), so
    // it lifted the bottom edge of the face instead of sinking it — and being
    // the last thing painted, it buried the bottom two corner screws (shadow
    // and all) under everything but a half-pixel sliver.
    //
    // The family paints no footer fill at all. The Toa and the Vulture both
    // declare a `footer` colour and never use it (grep -c = 0 in both); what
    // they draw is bare chassis plus an accent hairline at the footer line
    // (the-toa:2757-2764). Bowotto's hairline carries its own two-accent
    // identity, amber on the Muff side fading to violet on the Bow side, with
    // the family's transparent run-out at both margins so it never touches the
    // screws.
    {
        const float footerY = h - kFooterH;
        const float x0 = 42.0f, x1 = w - 42.0f;

        juce::ColourGradient footRule (amber.withAlpha (0.0f), x0, 0.0f,
                                       violet.withAlpha (0.0f), x1, 0.0f, false);
        footRule.addColour (0.22, amber .withAlpha (0.65f));
        footRule.addColour (0.78, violet.withAlpha (0.65f));
        g.setGradientFill (footRule);
        g.fillRect (juce::Rectangle<float> (x0, footerY - 1.0f, x1 - x0, 1.0f));
    }

    // Version string, bottom-right in the footer strip at the family's
    // position and type (the-toa:2771-2775: 10 pt bold, white @ 0.55,
    // getHeight() - 24). JucePlugin_VersionString, not a literal — CMake
    // derives it from project(TheBowotto VERSION ...), so the face cannot
    // disagree with the build the way the hardcoded "v0.4.0" could.
    g.setFont (juce::Font (juce::FontOptions (10.0f, juce::Font::bold)));
    g.setColour (juce::Colours::white.withAlpha (0.55f));
    g.drawText (juce::String ("v") + JucePlugin_VersionString,
                juce::Rectangle<int> (getWidth() - 42 - 100, getHeight() - 24, 100, 16),
                juce::Justification::centredRight);
}

//==============================================================================
void TheBowottoAudioProcessorEditor::drawMorphEmblem (juce::Graphics& g,
                                                      juce::Rectangle<float> area,
                                                      float m)
{
    // Guitar silhouette left, violin right, glowing with the morph position;
    // between them a run of dots that lights amber -> violet.
    auto drawInstrument = [&g] (juce::Rectangle<float> r, bool isViolin, float glow,
                                juce::Colour c)
    {
        juce::Path pth;
        const float cx = r.getCentreX();
        const float bodyTop = r.getY() + r.getHeight() * 0.34f;
        const float bodyBot = r.getBottom() - 2.0f;
        const float waist   = r.getWidth() * (isViolin ? 0.16f : 0.20f);
        const float hip     = r.getWidth() * (isViolin ? 0.30f : 0.36f);

        pth.startNewSubPath (cx, r.getY());
        pth.lineTo (cx, bodyTop);
        pth.startNewSubPath (cx, bodyTop);
        pth.cubicTo (cx - hip, bodyTop + 4.0f, cx - hip, bodyTop + 12.0f, cx - waist, bodyTop + 16.0f);
        pth.cubicTo (cx - hip - 3.0f, bodyTop + 22.0f, cx - hip - 2.0f, bodyBot - 2.0f, cx, bodyBot);
        pth.cubicTo (cx + hip + 2.0f, bodyBot - 2.0f, cx + hip + 3.0f, bodyTop + 22.0f, cx + waist, bodyTop + 16.0f);
        pth.cubicTo (cx + hip, bodyTop + 12.0f, cx + hip, bodyTop + 4.0f, cx, bodyTop);

        if (glow > 0.35f)
        {
            g.setColour (c.withAlpha ((glow - 0.35f) * 0.45f));
            g.strokePath (pth, juce::PathStrokeType (4.0f, juce::PathStrokeType::curved));
        }
        g.setColour (c.withAlpha (0.25f + 0.75f * glow));
        g.strokePath (pth, juce::PathStrokeType (1.5f));

        if (isViolin)
        {
            g.drawLine (cx - waist * 0.7f, bodyTop + 18.0f, cx - waist * 0.5f, bodyBot - 8.0f, 1.0f);
            g.drawLine (cx + waist * 0.7f, bodyTop + 18.0f, cx + waist * 0.5f, bodyBot - 8.0f, 1.0f);
        }
        else
            g.drawLine (cx - waist * 0.8f, bodyTop + 20.0f, cx + waist * 0.8f, bodyTop + 20.0f, 1.3f);
    };

    auto left  = area.removeFromLeft (56.0f);
    auto right = area.removeFromRight (56.0f);

    drawInstrument (left,  false, 1.0f - m, amberGlow);
    drawInstrument (right, true,  m,        violetGlow);

    // The morph ladder between them.
    const int   dots = 9;
    const float y = area.getCentreY();
    for (int i = 0; i < dots; ++i)
    {
        const float t  = (float) i / (float) (dots - 1);
        const float dx = area.getX() + t * area.getWidth();
        const bool  lit = std::abs (t - m) < 0.5f / (float) (dots - 1)
                          || (m > 0.999f && i == dots - 1) || (m < 0.001f && i == 0);
        const auto  c = morphBlend (t);

        if (lit)
        {
            g.setColour (c.withAlpha (0.35f));
            g.fillEllipse (dx - 5.0f, y - 5.0f, 10.0f, 10.0f);
        }
        g.setColour (c.withAlpha (lit ? 1.0f : 0.28f));
        g.fillEllipse (dx - 2.2f, y - 2.2f, 4.4f, 4.4f);
    }
}

//==============================================================================
void TheBowottoAudioProcessorEditor::resized()
{
    // Boxes grow by exactly the 10 px the thin ring costs, so the DISH is
    // the same size it was before (knobR 24 / 73 / 23) while the arc is
    // the Toa's.
    const int muffKnob = 100, bowKnob = 86, big = 200, util = 76;

    // --- the two top view tabs -------------------------------------------------
    const float tabW = 112.0f, tabH = 24.0f, tabGap = 8.0f;
    const float tabsTotal = tabW * (float) kNumViews + tabGap * (float) (kNumViews - 1);
    const float tabStartX = ((float) getWidth() - tabsTotal) * 0.5f;

    for (int i = 0; i < kNumViews; ++i)
        viewTabBounds[(size_t) i] = { tabStartX + (float) i * (tabW + tabGap), 80.0f, tabW, tabH };

    // Both halves share their row centre-lines (236 and 360) so the eye runs
    // straight across the face through MORPH.
    // THE MUFF (left panel 106..374): four chunky pedal knobs, 2 x 2.
    muffOn.setBounds  (118, 138, 66, 24);
    sustain.setBounds (132, 186, muffKnob, muffKnob);
    tone.setBounds    (248, 186, muffKnob, muffKnob);
    scoop.setBounds   (132, 310, muffKnob, muffKnob);
    gain.setBounds    (248, 310, muffKnob, muffKnob);

    // MORPH: dead centre under the glass.
    morph.setBounds   (390, 198, big, big);

    // THE BOW (right panel 606..874): five finer controls, 3 + 2.
    swell.setBounds   (611, 193, bowKnob, bowKnob);
    force.setBounds   (697, 193, bowKnob, bowKnob);
    vibrato.setBounds (783, 193, bowKnob, bowKnob);
    rosin.setBounds   (654, 317, bowKnob, bowKnob);
    section.setBounds (740, 317, bowKnob, bowKnob);
    body.setBounds    (778, 138, 84, 24);

    // IN / OUT rails.
    gateKnob.setBounds (24, 250, util, util);
    output.setBounds   (getWidth() - 100, 250, util, util);

    tunerRibbonBounds = { ((float) getWidth() - 640.0f) * 0.5f, 474.0f, 640.0f, 48.0f };

    // PEDALS TAKEOVER PANEL
    tabDisplay.setBounds (106, 104, 768, 412);
}
