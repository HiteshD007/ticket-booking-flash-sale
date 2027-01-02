const LAMPS = [0, 1, 2, 3].flatMap((x) => [0, 1, 2].map((y) => ({ x, y })));
const STRIPES = [-5, -3, -1, 1, 3, 5];
/** Rows of spectators: a dashed ellipse per row costs one element instead of hundreds of dots. */
const CROWD = [
  { rx: 338, ry: 138, dash: "3 7", tone: "#8fa0d4" }, { rx: 352, ry: 146, dash: "3 5", tone: "#5f71ad" },
  { rx: 366, ry: 154, dash: "2 8", tone: "#d9dff3" }, { rx: 392, ry: 170, dash: "3 6", tone: "#5f71ad" },
  { rx: 406, ry: 178, dash: "2 7", tone: "#8fa0d4" }, { rx: 420, ry: 186, dash: "3 9", tone: "#4d5d96" },
];

function Floodlight({ x, y, height, scale }: { x: number; y: number; height: number; scale: number }) {
  return (
    <g transform={`translate(${x} ${y})`}>
      <path d={`M${-5 * scale} ${height}L-2 0H2L${5 * scale} ${height}Z`} fill="#4a5a92" />
      <g transform={`scale(${scale})`}>
        <ellipse rx={74} ry={52} fill="url(#glow)" />
        <rect x={-28} y={-22} width={56} height={42} rx={4} fill="#2c3b70" />
        {LAMPS.map((l) => <circle key={`${l.x}-${l.y}`} cx={-19.5 + l.x * 13} cy={-13 + l.y * 12} r={4.6} fill="#fffdf0" />)}
      </g>
    </g>
  );
}

/** A floodlit ground at night. Decoration only, so screen readers skip it. */
export function GroundArt({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 900 560" preserveAspectRatio="xMidYMax slice" className={className} aria-hidden="true">
      <defs>
        <radialGradient id="glow"><stop offset="0" stopColor="#fffbe0" stopOpacity=".55" /><stop offset="1" stopColor="#fffbe0" stopOpacity="0" /></radialGradient>
        <linearGradient id="beam" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stopColor="#fffbe0" stopOpacity=".2" /><stop offset="1" stopColor="#fffbe0" stopOpacity="0" /></linearGradient>
        <radialGradient id="grass" cy=".4"><stop offset="0" stopColor="#4fa35a" /><stop offset="1" stopColor="#226b3b" /></radialGradient>
        <clipPath id="outfield"><ellipse cx="450" cy="350" rx="318" ry="126" /></clipPath>
      </defs>
      <Floodlight x={228} y={92} height={170} scale={0.8} />
      <Floodlight x={672} y={92} height={170} scale={0.8} />
      <ellipse cx="450" cy="362" rx="436" ry="200" fill="#16224a" />
      <ellipse cx="450" cy="350" rx="430" ry="194" fill="#1f2d5c" />
      <ellipse cx="450" cy="350" rx="379" ry="162" fill="#121c3f" />
      <ellipse cx="450" cy="350" rx="374" ry="159" fill="#263668" />
      {CROWD.map((c) => <ellipse key={c.rx} cx="450" cy="350" rx={c.rx} ry={c.ry} fill="none" stroke={c.tone} strokeWidth="4" strokeDasharray={c.dash} />)}
      <ellipse cx="450" cy="350" rx="325" ry="130" fill="#0f1836" />
      <g clipPath="url(#outfield)">
        <rect x="120" y="215" width="660" height="270" fill="url(#grass)" />
        {STRIPES.map((i) => <path key={i} d={`M${450 + i * 42} 215h42l${i * 14} 270h-54Z`} fill="#fff" opacity=".07" />)}
      </g>
      <ellipse cx="450" cy="350" rx="306" ry="119" fill="none" stroke="#fff" strokeWidth="3" />
      <ellipse cx="450" cy="348" rx="150" ry="58" fill="none" stroke="#fff" strokeOpacity=".6" strokeWidth="2" strokeDasharray="7 7" />
      <path d="M436 312h28l10 76h-48Z" fill="#dcc48d" />
      <path d="M433 322h34M426 378h48" stroke="#fff" strokeWidth="2" />
      <path d="M446 320v-13M450 320v-13M454 320v-13M443 376v-18M450 376v-18M457 376v-18" stroke="#fff8dc" strokeWidth="2.4" />
      <path d="M200 92 120 440 520 440 256 92Z" fill="url(#beam)" />
      <path d="M700 92 780 440 380 440 644 92Z" fill="url(#beam)" />
      <Floodlight x={62} y={150} height={300} scale={1.15} />
      <Floodlight x={838} y={150} height={300} scale={1.15} />
    </svg>
  );
}
