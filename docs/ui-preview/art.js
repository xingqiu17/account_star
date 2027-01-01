// 静态矢量页头，无网络资源。
const logo = `<svg viewBox="0 0 76 76" width="34" height="34" aria-hidden="true">
<rect width="76" height="76" rx="20" fill="#ffbf32"/>
<g transform="translate(-16 -16)"><path fill="#32250d" d="M40 28H69Q76 28 76 35V74Q76 80 70 80H40Q31 80 31 71V37Q31 28 40 28Z"/>
<path fill="#fffcf6" d="M40 67H71V75H40C34 75 34 67 40 67ZM65 33L66.6 36.4 70 38 66.6 39.6 65 43 63.4 39.6 60 38 63.4 36.4Z"/>
<path fill="#ffca56" d="M53 34C55 43 58 46 67 48C58 50 55 53 53 62C51 53 48 50 39 48C48 46 51 43 53 34Z"/></g></svg>`;

const mountain = `<svg class="landscape" viewBox="0 0 390 184" preserveAspectRatio="none" aria-hidden="true">
<circle fill="#fff9dc" cx="304" cy="50" r="29"/>
<path fill="#fff7d9" opacity=".7" d="M182 86Q212 72 225 74T257 67L278 62L315 74Q338 61 357 62L390 42V184H0V103Z"/>
<path fill="#face75" d="M130 107C205 98 237 93 276 81S339 75 390 48V184H0V118Z"/>
<path fill="#eeb04b" d="M176 118C224 104 250 111 276 101S310 83 331 83S364 78 390 66V184H0V152Z"/>
<path fill="#fff3c7" d="M0 110C84 80 180 112 257 109Q310 108 390 99V184H0Z"/>
<path fill="#d49135" d="M220 129C306 117 321 105 354 91Q368 87 390 80V132Z"/>
<path fill="#ffdc86" d="M0 124C90 108 231 146 390 111V184H0Z"/>
<path fill="#f6bd50" d="M0 170Q40 158 122 170C195 181 294 147 334 142Q356 138 390 126V184H0Z"/>
<path fill="#a26b2e" d="M227 184Q320 176 390 136V184Z"/>
<g fill="#a26b2e">${Array.from({length:22},(_,i)=>{
    let x=321+i*3.4, y=172-i*1.36, h=6+Math.sin(i*13)*5+i*.8+(i%6===0?12:0);
    return `<path transform="translate(${x} ${y}) scale(${h/28})" d="M0-28L-4-17H-2L-6-10H-3L-7-3H-1V4H1V-3H7L3-10H6L2-17H4Z"/>`;
}).join('')}</g>
<g fill="none" stroke="#805424" stroke-linecap="round" stroke-width="1.5">
<path d="M238 43q5-1 9 3q3-6 9-7M261 29q3 0 6 2q2-4 5-5M227 55q3 0 5 2q1-3 5-4"/></g>
</svg>`;

const branch = `<svg class="branch" viewBox="0 0 156 152" aria-hidden="true">
<g fill="none" stroke="currentColor" stroke-linecap="round">
<path d="M132 155Q112 92 38 49M110 113Q92 87 45 87M97 94Q84 65 88 31M116 120Q112 85 129 60M67 68Q48 47 50 28M89 98Q72 101 56 116M62 57L66 32"/>
<path stroke-width="2" d="M131 151L118 124"/></g>
<g fill="currentColor"><path d="M57 61Q30 58 19 37Q43 40 57 61M50 38Q38 24 48 9Q56 27 50 38M88 70Q67 52 74 43Q92 55 88 70M86 53Q87 23 100 8Q106 32 86 53M88 97Q51 112 37 97Q52 93 88 97M57 88Q32 90 13 74Q42 71 57 88M118 88Q110 58 125 35Q130 63 118 88M116 112Q121 87 151 75Q139 103 116 112M106 109Q97 137 84 139Q82 122 106 109"/></g>
<g fill="#ffbf32"><circle cx="63" cy="34" r="8"/><circle cx="48" cy="119" r="9"/><circle cx="63" cy="114" r="7"/><circle cx="133" cy="56" r="10"/><circle cx="135" cy="71" r="6"/></g>
<path stroke="#fff8d7" fill="none" d="M59 32l3-3M128 53l3-3M43 117l3-3" stroke-width="2" stroke-linecap="round"/>
</svg>`;

const kitten = `<svg class="cat" viewBox="0 0 146 118" aria-hidden="true">
<ellipse fill="#ba7626" opacity=".18" cx="78" cy="102" rx="64" ry="6"/>
<g stroke="#553921" stroke-width="2.3" stroke-linejoin="round" stroke-linecap="round">
<path fill="#ffc348" d="M19 84H120Q134 84 128 99L23 102Q13 101 19 84Z"/>
<path fill="#fff6da" d="M23 89L130 85Q125 92 130 98L24 102Q17 101 23 89Z"/>
<path fill="#fffdf0" d="M46 80C57 43 84 32 106 41C126 46 140 77 124 83Q118 86 46 86Z"/>
<path fill="#f9b24b" stroke="none" d="M79 42Q105 31 120 53Q112 68 93 62Q80 56 79 42Z"/>
<path fill="#fffdf0" d="M110 69C86 62 84 87 110 86Q135 86 132 68M22 60L23 36L40 48Q49 45 56 48L72 36L73 60Q86 88 48 87Q11 88 22 60Z"/>
<path fill="#ffbf54" stroke="none" d="M24 39L39 49Q41 59 23 59ZM57 49L71 39L71 61Q56 57 57 49Z"/>
<path fill="none" d="M32 66q4 5 8 0M55 66q4 5 8 0M45 71l2 2 2-2M16 70l10 2M15 76l11-1M70 71l9-2M70 75l9 1"/>
<path fill="#fffdf0" d="M37 83C27 76 20 90 32 90Q39 90 37 83M70 82C59 77 55 91 66 90Q74 90 70 82"/>
<path fill="#fff5c5" d="M98 5Q100 15 108 16Q99 18 98 27Q96 18 88 16Q97 14 98 5Z"/>
<path fill="none" d="M55 29l6-6h-6M64 19l9-9h-9M12 44V34M7 39h10"/></g>
<path fill="none" stroke="#e9a080" stroke-width="3" stroke-linecap="round" d="M30 73h5M60 73h5"/></svg>`;
